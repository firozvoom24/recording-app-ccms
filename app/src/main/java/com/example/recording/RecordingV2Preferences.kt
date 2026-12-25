package com.example.recording

import android.content.Context
import android.content.SharedPreferences

/** Device-local opt-in; the existing V1 capture and enterprise policy are unchanged. */
internal object RecordingV2Preferences {
    const val ENABLED = "enabled"
    const val LAST_RESULT = "last_result"

    fun store(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("recording_v2_pilot", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = store(context).getBoolean(ENABLED, false)

    fun result(context: Context, value: String) {
        store(context).edit().putString(LAST_RESULT, value).apply()
    }
}
