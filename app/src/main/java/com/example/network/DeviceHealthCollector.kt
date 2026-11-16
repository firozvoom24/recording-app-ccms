package com.example.network

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import com.example.recording.DeviceCompatibilityInspector
import com.example.recording.RecordingCapabilityState

data class DeviceHealthSnapshot(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val networkType: String,
    val isNetworkConnected: Boolean,
    val isUnmeteredNetwork: Boolean,
    val availableStorageBytes: Long,
    val appVersion: String,
    val androidVersion: String,
    val apiLevel: Int,
    val recordingCapability: RecordingCapabilityState,
) {
    val availableStorageMb: Long
        get() = availableStorageBytes / (1024L * 1024L)
}

class DeviceHealthCollector(
    private val context: Context,
    private val compatibilityInspector: DeviceCompatibilityInspector,
) {
    fun collect(hasVerifiedTwoWayTest: Boolean = false): DeviceHealthSnapshot {
        val (batteryPercent, isCharging) = readBattery()
        val (networkType, isConnected, isUnmetered) = readNetwork()
        val availableBytes = readAvailableStorageBytes()
        val appVersion = readAppVersion()
        val compatibility = compatibilityInspector.inspect(hasVerifiedTwoWayTest)

        return DeviceHealthSnapshot(
            batteryPercent = batteryPercent,
            isCharging = isCharging,
            networkType = networkType,
            isNetworkConnected = isConnected,
            isUnmeteredNetwork = isUnmetered,
            availableStorageBytes = availableBytes,
            appVersion = appVersion,
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            apiLevel = Build.VERSION.SDK_INT,
            recordingCapability = compatibility.capabilityState,
        )
    }

    private fun readBattery(): Pair<Int, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun readNetwork(): Triple<String, Boolean, Boolean> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Triple("UNAVAILABLE", false, false)
        val network = cm.activeNetwork ?: return Triple("OFFLINE", false, false)
        val caps = cm.getNetworkCapabilities(network) ?: return Triple("OFFLINE", false, false)
        val connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            else -> if (connected) "OTHER" else "OFFLINE"
        }
        return Triple(type, connected, unmetered)
    }

    private fun readAvailableStorageBytes(): Long {
        return try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        } catch (_: Exception) {
            0L
        }
    }

    fun readAppVersion(): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }
}
