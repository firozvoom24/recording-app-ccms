package com.example.network

import com.example.security.TokenManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

interface CcmsApiService {
    @POST("api/v1/auth/refresh")
    suspend fun refreshToken(@Body request: RefreshTokenRequest): RefreshTokenResponse

    @POST("api/v1/devices/enroll")
    suspend fun enrollDevice(@Body request: EnrollDeviceRequest): EnrollDeviceResponse

    @POST("api/v1/devices/heartbeat")
    suspend fun sendHeartbeat(@Body request: DeviceHeartbeatRequest): DeviceHeartbeatResponse

    @GET("api/v1/devices/config")
    suspend fun fetchDeviceConfig(): DeviceConfigResponse

    @POST("api/v1/calls")
    suspend fun createCall(@Body request: CreateCallRequest): CreateCallResponse

    @POST("api/v1/recordings/initiate")
    suspend fun initiateRecording(@Body request: InitiateRecordingRequest): InitiateRecordingResponse

    @POST("api/v1/recordings/{id}/upload-authorize")
    suspend fun authorizeUpload(
        @Path("id") recordingUuid: String,
        @Body request: UploadAuthorizeRequest,
    ): UploadAuthorizeResponse

    @POST("api/v1/recordings/{id}/complete")
    suspend fun completeUpload(
        @Path("id") recordingUuid: String,
        @Body request: CompleteRecordingUploadRequest,
    ): CompleteRecordingUploadResponse
}

class DynamicBaseUrlInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val configuredUrl = BackendConfig.API_BASE_URL
        if (configuredUrl.isBlank()) {
            throw IOException("Backend API URL is not configured in BuildConfig.")
        }
        val targetBase = configuredUrl.toHttpUrlOrNull()
            ?: throw IOException("Invalid Backend API URL in BuildConfig: $configuredUrl")

        val rebuiltUrl = original.url.newBuilder()
            .scheme(targetBase.scheme)
            .host(targetBase.host)
            .port(targetBase.port)
            .build()

        val updated = original.newBuilder()
            .url(rebuiltUrl)
            .header("X-Correlation-ID", UUID.randomUUID().toString())
            .build()
        return chain.proceed(updated)
    }
}

class AuthHeaderInterceptor(
    private val tokenManager: TokenManager,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.encodedPath.endsWith("/devices/enroll") ||
            request.url.encodedPath.endsWith("/auth/refresh")
        ) {
            return chain.proceed(request)
        }
        val token = runBlocking { tokenManager.getAccessToken() }
        val authed = if (!token.isNullOrBlank()) {
            request.newBuilder()
                .header("Authorization", "Bearer $token")
                .build()
        } else {
            request
        }
        return chain.proceed(authed)
    }
}

class JwtRefreshAuthenticator(
    private val tokenManager: TokenManager,
    private val moshi: Moshi,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null
        if (response.request.url.encodedPath.endsWith("/auth/refresh")) return null

        val refreshToken = runBlocking { tokenManager.getRefreshToken() } ?: return null
        val deviceUuid = runBlocking { tokenManager.getDeviceUuid() } ?: return null
        val baseUrl = BackendConfig.API_BASE_URL
        if (baseUrl.isBlank()) return null

        val refreshClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        val bodyJson = moshi.adapter(RefreshTokenRequest::class.java)
            .toJson(RefreshTokenRequest(refreshToken = refreshToken))
        val reqBody = RequestBody.create("application/json; charset=utf-8".toMediaType(), bodyJson)
        val refreshReq = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/v1/auth/refresh")
            .post(reqBody)
            .build()

        return try {
            refreshClient.newCall(refreshReq).execute().use { refreshResp ->
                if (!refreshResp.isSuccessful) return null
                val raw = refreshResp.body?.string() ?: return null
                val parsed = moshi.adapter(RefreshTokenResponse::class.java).fromJson(raw)
                    ?: return null
                runBlocking {
                    tokenManager.saveTokens(
                        accessToken = parsed.accessToken,
                        refreshToken = parsed.refreshToken ?: refreshToken,
                        deviceUuid = deviceUuid,
                    )
                }
                response.request.newBuilder()
                    .header("Authorization", "Bearer ${parsed.accessToken}")
                    .build()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun responseCount(response: Response): Int {
        var result = 1
        var prior = response.priorResponse
        while (prior != null) {
            result++
            prior = prior.priorResponse
        }
        return result
    }
}

class AzureBlobUploader(
    private val client: OkHttpClient,
) {
    fun uploadEncryptedFile(
        uploadUrl: String,
        encryptedFile: File,
        sha256Checksum: String,
        contentType: String = "audio/mp4",
    ) {
        require(encryptedFile.exists() && encryptedFile.length() > 0L) {
            "Recording file missing for upload"
        }
        val body = encryptedFile.asRequestBody(contentType.toMediaType())
        val request = Request.Builder()
            .url(uploadUrl)
            .put(body)
            .header("x-ms-blob-type", "BlockBlob")
            .header("x-ms-meta-sha256", sha256Checksum)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    "Blob storage upload failed with HTTP ${response.code}: ${response.message}",
                )
            }
        }
    }
}

object NetworkFactory {
    fun createMoshi(): Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    fun createApiService(tokenManager: TokenManager, moshi: Moshi = createMoshi()): CcmsApiService {
        val logging = HttpLoggingInterceptor().apply {
            // Never log Authorization headers or audio payloads
            level = HttpLoggingInterceptor.Level.BASIC
            redactHeader("Authorization")
        }

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(DynamicBaseUrlInterceptor())
            .addInterceptor(AuthHeaderInterceptor(tokenManager))
            .addInterceptor(logging)
            .authenticator(JwtRefreshAuthenticator(tokenManager, moshi))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl("https://placeholder.invalid/")
            .client(okHttp)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(CcmsApiService::class.java)
    }

    fun createBlobUploader(): AzureBlobUploader {
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        return AzureBlobUploader(client)
    }
}
