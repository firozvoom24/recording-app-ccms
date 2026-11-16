package com.example.security

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.nio.charset.StandardCharsets

private val Context.ccmsPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ccms_secure_prefs",
)

class TokenManager(
    private val context: Context,
    private val cryptoProvider: CryptoProvider,
) {
    private val keyEncryptedAccessToken = stringPreferencesKey("enc_access_token")
    private val keyEncryptedRefreshToken = stringPreferencesKey("enc_refresh_token")
    private val keyDeviceUuid = stringPreferencesKey("device_uuid")

    suspend fun saveTokens(
        accessToken: String,
        refreshToken: String?,
        deviceUuid: String,
    ) {
        val encAccess = seal(accessToken)
        val encRefresh = refreshToken?.let { seal(it) }
        context.ccmsPrefsDataStore.edit { prefs ->
            prefs[keyEncryptedAccessToken] = encAccess
            if (encRefresh != null) {
                prefs[keyEncryptedRefreshToken] = encRefresh
            }
            prefs[keyDeviceUuid] = deviceUuid
        }
    }

    suspend fun getAccessToken(): String? {
        val encoded = context.ccmsPrefsDataStore.data.first()[keyEncryptedAccessToken] ?: return null
        return unseal(encoded)
    }

    suspend fun getRefreshToken(): String? {
        val encoded = context.ccmsPrefsDataStore.data.first()[keyEncryptedRefreshToken] ?: return null
        return unseal(encoded)
    }

    suspend fun getDeviceUuid(): String? {
        return context.ccmsPrefsDataStore.data.first()[keyDeviceUuid]
    }

    suspend fun clearSession() {
        context.ccmsPrefsDataStore.edit { prefs ->
            prefs.remove(keyEncryptedAccessToken)
            prefs.remove(keyEncryptedRefreshToken)
        }
    }

    private fun seal(plaintext: String): String {
        val payload = cryptoProvider.encrypt(plaintext.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(payload.toFramedBytes(), Base64.NO_WRAP)
    }

    private fun unseal(encoded: String): String? {
        return try {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val decrypted = cryptoProvider.decrypt(EncryptedPayload.fromFramedBytes(raw))
            String(decrypted, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
