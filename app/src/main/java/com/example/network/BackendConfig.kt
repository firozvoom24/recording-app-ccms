package com.example.network

import com.example.BuildConfig

object BackendConfig {
    /**
     * Backend API Base URL configured strictly in code/Gradle BuildConfig
     * (`app/build.gradle.kts` -> `CCMS_API_BASE_URL`). Never editable in frontend UI.
     */
    val API_BASE_URL: String = normalizeUrl(BuildConfig.CCMS_API_BASE_URL)

    fun isHttpsOrLocal(): Boolean {
        return API_BASE_URL.startsWith("https://") ||
            API_BASE_URL.startsWith("http://10.0.2.2") ||
            API_BASE_URL.startsWith("http://localhost") ||
            API_BASE_URL.startsWith("http://127.0.0.1")
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }
}
