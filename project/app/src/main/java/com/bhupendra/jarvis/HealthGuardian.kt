package com.bhupendra.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.Locale

data class HealthSnapshot(
    val batteryPercent: Int,
    val charging: Boolean,
    val storageFreePercent: Int,
    val storageFreeGb: Double,
    val network: String,
)

object HealthGuardian {
    private fun sp(c: Context) = c.getSharedPreferences("jarvis_health", 0)

    var enabled: Boolean
        get() = sp(JarvisApp.app).getBoolean("enabled", true)
        set(value) = sp(JarvisApp.app).edit().putBoolean("enabled", value).apply()

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", true)
    fun setEnabled(c: Context, value: Boolean) = sp(c).edit().putBoolean("enabled", value).apply()

    fun snapshot(c: Context): HealthSnapshot {
        val battery = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        val blockSize = stat.blockSizeLong
        val free = stat.availableBlocksLong * blockSize
        val total = stat.blockCountLong * blockSize
        val freePercent = if (total > 0) ((free * 100) / total).toInt() else -1
        val freeGb = free.toDouble() / (1024.0 * 1024.0 * 1024.0)

        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }?.let {
            when {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
                it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                it.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
                else -> "Connected"
            }
        } ?: "Offline"
        return HealthSnapshot(percent, charging, freePercent, freeGb, network)
    }

    fun briefing(c: Context): String {
        val s = snapshot(c)
        val battery = if (s.batteryPercent >= 0) "${s.batteryPercent}%${if (s.charging) ", charging" else ", not charging"}" else "unavailable"
        val storage = if (s.storageFreePercent >= 0)
            "${String.format(Locale.US, "%.1f", s.storageFreeGb)} GB free (${s.storageFreePercent}%)"
        else "unavailable"
        return "Device health: battery $battery; storage $storage; network ${s.network.lowercase(Locale.US)}."
    }

    fun tryHandle(c: Context, raw: String): String? {
        val t = Instant.normalized(raw)
        val match = Regex("^(?:device health|health check|system health|phone health|battery health|storage status|storage check|network status|network check|device status|system status)$").matches(t)
        if (match) return briefing(c)
        return null
    }

    fun startupCheck(c: Context) {
        if (!enabled(c)) return
        val s = snapshot(c)
        val warnings = mutableListOf<String>()
        if (s.batteryPercent in 0..15) warnings += "Battery only ${s.batteryPercent}%"
        if (s.storageFreePercent in 0..10) warnings += "Storage only ${s.storageFreePercent}% free"
        if (warnings.isEmpty()) return
        notify(c, "Jarvis health warning", warnings.joinToString(". "))
    }

    private fun notify(c: Context, title: String, message: String) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("jarvis_health", "Jarvis device health", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                c,
                9401,
                Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = android.app.Notification.Builder(c, "jarvis_health")
                .setSmallIcon(R.drawable.ic_reactor)
                .setContentTitle(title)
                .setContentText(message)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(9401, n)
        } catch (_: Exception) { }
    }
}
