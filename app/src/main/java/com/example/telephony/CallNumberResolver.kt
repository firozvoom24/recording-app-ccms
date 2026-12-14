package com.example.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CallLog
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.data.local.entity.CallDirection
import kotlin.math.abs

data class CallLogResolution(
    val phoneNumber: String?,
    val contactName: String?,
    val direction: CallDirection?,
    val callDurationSec: Long,
    val startDeltaMs: Long = Long.MAX_VALUE,
)

object CallNumberResolver {

    @SuppressLint("MissingPermission")
    fun resolveOwnSimNumber(context: Context, simSlotIndex: Int? = null): String? {
        val hasPhoneNumbers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPhoneNumbers && !hasPhoneState) return null

        try {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val subs = sm?.activeSubscriptionInfoList.orEmpty()
            val orderedSubs = if (simSlotIndex != null) {
                subs.sortedBy { if (it.simSlotIndex == simSlotIndex) 0 else 1 }
            } else {
                subs
            }
            for (info in orderedSubs) {
                val num = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { sm?.getPhoneNumber(info.subscriptionId) }.getOrNull()
                } else {
                    @Suppress("DEPRECATION")
                    info.number
                }
                val cleaned = sanitizePhoneNumber(num)
                if (cleaned != null) return cleaned
            }
        } catch (_: SecurityException) {
            // Fall through to TelephonyManager fallback
        } catch (_: Exception) {
            // Ignore
        }

        return try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            sanitizePhoneNumber(tm?.line1Number)
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun resolveCallLogEntry(
        context: Context,
        callStartUtc: Long,
        callEndUtc: Long,
    ): CallLogResolution? {
        val hasCallLog = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCallLog) return null

        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
        )
        val minWindowMs = callStartUtc - 30_000L
        val maxWindowMs = callEndUtc + 30_000L

        return try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                "${CallLog.Calls.DATE} >= ?",
                arrayOf(minWindowMs.toString()),
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                val numberIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val durationIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)

                var bestMatch: CallLogResolution? = null
                var bestDeltaMs = Long.MAX_VALUE
                var checked = 0

                while (cursor.moveToNext() && checked < 10) {
                    checked++
                    val rawNumber = if (numberIdx >= 0) cursor.getString(numberIdx) else null
                    val rawName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim()?.takeIf { it.isNotEmpty() } else null
                    val dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    if (dateMs > maxWindowMs) continue

                    val cleaned = sanitizePhoneNumber(rawNumber)
                    val callType = if (typeIdx >= 0) cursor.getInt(typeIdx) else -1
                    val durationSec = if (durationIdx >= 0) cursor.getLong(durationIdx) else 0L
                    val dir = when (callType) {
                        CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
                        CallLog.Calls.INCOMING_TYPE,
                        CallLog.Calls.MISSED_TYPE,
                        CallLog.Calls.REJECTED_TYPE -> CallDirection.INCOMING
                        else -> null
                    }

                    val delta = abs(dateMs - callStartUtc)
                    if (cleaned != null && delta < bestDeltaMs) {
                        bestDeltaMs = delta
                        bestMatch = CallLogResolution(
                            phoneNumber = cleaned,
                            contactName = rawName,
                            direction = dir,
                            callDurationSec = durationSec,
                            startDeltaMs = delta,
                        )
                    } else if (bestMatch == null) {
                        bestMatch = CallLogResolution(
                            phoneNumber = cleaned,
                            contactName = rawName,
                            direction = dir,
                            callDurationSec = durationSec,
                            startDeltaMs = delta,
                        )
                    }
                }
                bestMatch
            }
        } catch (_: Exception) {
            null
        }
    }

    fun sanitizePhoneNumber(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isBlank()) return null
        if (trimmed == "-1" || trimmed == "-2" || trimmed == "-3") return null
        if (trimmed.equals("unknown", ignoreCase = true) || trimmed.equals("private", ignoreCase = true)) {
            return null
        }
        return trimmed
    }
}
