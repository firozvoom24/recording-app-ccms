package com.example.network

import android.util.Base64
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
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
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

    @POST("api/v1/recordings/{id}/direct-upload")
    suspend fun directUpload(
        @Path("id") recordingUuid: String,
        @Header("X-Content-Sha256") sha256Checksum: String,
        @Header("X-File-Size-Bytes") fileSizeBytes: Long,
        @Body audioBody: RequestBody,
    ): CompleteRecordingUploadResponse

    @POST("api/v1/recordings/{id}/chunk-upload")
    suspend fun chunkUpload(
        @Path("id") recordingUuid: String,
        @Header("X-Chunk-Index") chunkIndex: Int,
        @Header("X-Total-Chunks") totalChunks: Int,
        @Header("X-Content-Sha256") sha256Checksum: String,
        @Header("X-File-Size-Bytes") fileSizeBytes: Long,
        @Body chunkBody: RequestBody,
    ): CompleteRecordingUploadResponse

    @GET("api/v1/recordings/upload-health")
    suspend fun checkUploadHealth(): UploadHealthResponse
}

class TokenRefresher(
    private val tokenManager: TokenManager,
    private val moshi: Moshi,
) {
    private val refreshClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun isTokenExpiredOrExpiringSoon(jwt: String, leewaySeconds: Long = 60L): Boolean {
        return try {
            val parts = jwt.split('.')
            if (parts.size < 2) return false
            val payloadBytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val payloadJson = JSONObject(String(payloadBytes, StandardCharsets.UTF_8))
            val expSec = payloadJson.optLong("exp", -1L)
            if (expSec <= 0L) return false
            val nowSec = System.currentTimeMillis() / 1000L
            nowSec >= (expSec - leewaySeconds)
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun ensureValidAccessToken(failedAccessToken: String? = null, forceRefresh: Boolean = false): String? {
        val currentToken = runBlocking { tokenManager.getAccessToken() }
        if (!currentToken.isNullOrBlank()) {
            if (failedAccessToken != null &&
                currentToken != failedAccessToken &&
                !isTokenExpiredOrExpiringSoon(currentToken, 15L)
            ) {
                return currentToken
            }
            if (!forceRefresh && !isTokenExpiredOrExpiringSoon(currentToken, 60L)) {
                return currentToken
            }
        }

        val refreshToken = runBlocking { tokenManager.getRefreshToken() } ?: return currentToken
        val deviceUuid = runBlocking { tokenManager.getDeviceUuid() } ?: return currentToken
        val baseUrl = BackendConfig.API_BASE_URL
        if (baseUrl.isBlank()) return currentToken

        val bodyJson = moshi.adapter(RefreshTokenRequest::class.java)
            .toJson(RefreshTokenRequest(refreshToken = refreshToken))
        val reqBody = bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType())
        val refreshReq = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/v1/auth/refresh")
            .header("X-Correlation-ID", UUID.randomUUID().toString())
            .post(reqBody)
            .build()

        return try {
            refreshClient.newCall(refreshReq).execute().use { refreshResp ->
                if (!refreshResp.isSuccessful) {
                    return if (forceRefresh) null else currentToken
                }
                val raw = refreshResp.body?.string() ?: return if (forceRefresh) null else currentToken
                val parsed = moshi.adapter(RefreshTokenResponse::class.java).fromJson(raw)
                    ?: return if (forceRefresh) null else currentToken
                runBlocking {
                    tokenManager.saveTokens(
                        accessToken = parsed.accessToken,
                        refreshToken = parsed.refreshToken ?: refreshToken,
                        deviceUuid = deviceUuid,
                    )
                }
                parsed.accessToken
            }
        } catch (_: Exception) {
            if (forceRefresh) null else currentToken
        }
    }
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
    private val tokenRefresher: TokenRefresher,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.encodedPath.endsWith("/devices/enroll") ||
            request.url.encodedPath.endsWith("/auth/refresh")
        ) {
            return chain.proceed(request)
        }
        val token = tokenRefresher.ensureValidAccessToken(forceRefresh = false)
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
    private val tokenRefresher: TokenRefresher,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null
        if (response.request.url.encodedPath.endsWith("/auth/refresh")) return null

        val failedToken = response.request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val freshToken = tokenRefresher.ensureValidAccessToken(
            failedAccessToken = failedToken,
            forceRefresh = true,
        ) ?: return null

        return response.request.newBuilder()
            .header("Authorization", "Bearer $freshToken")
            .build()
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

class LocalBlobUploader(
    private val client: OkHttpClient,
) {
    fun uploadEncryptedFile(
        uploadUrl: String,
        encryptedFile: File,
        contentType: String = "audio/mp4",
    ) {
        require(encryptedFile.exists() && encryptedFile.length() > 0L) {
            "Recording file missing for upload"
        }
        val resolvedUrl = resolveUploadUrl(uploadUrl)
        val body = encryptedFile.asRequestBody(contentType.toMediaType())
        val request = Request.Builder()
            .url(resolvedUrl)
            .put(body)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    "Local storage upload failed with HTTP ${response.code}: ${response.message}",
                )
            }
        }
    }

    private fun resolveUploadUrl(rawUrl: String): String {
        val parsed = rawUrl.toHttpUrlOrNull() ?: return rawUrl
        if (!parsed.encodedPath.contains("/api/v1/recordings/") ||
            !parsed.encodedPath.endsWith("/blob-upload")
        ) {
            return rawUrl
        }
        val base = BackendConfig.API_BASE_URL.toHttpUrlOrNull() ?: return rawUrl
        return parsed.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .build()
            .toString()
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
        val tokenRefresher = TokenRefresher(tokenManager, moshi)

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(DynamicBaseUrlInterceptor())
            .addInterceptor(AuthHeaderInterceptor(tokenRefresher))
            .addInterceptor(logging)
            .authenticator(JwtRefreshAuthenticator(tokenRefresher))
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

    fun createBlobUploader(): LocalBlobUploader {
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        return LocalBlobUploader(client)
    }
}
