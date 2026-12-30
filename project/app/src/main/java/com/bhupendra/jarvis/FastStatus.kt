package com.bhupendra.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.StatFs
import android.app.ActivityManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small, deterministic status-query fast path. It runs before the general command
 * normalizer/router and never calls an AI provider, network, Accessibility, or screen capture.
 */
internal object FastStatus {
    internal enum class Kind { BATTERY, TIME, DATE, STORAGE, MEMORY, TEMPERATURE, NETWORK, SUMMARY }

    internal fun classify(raw: String): Kind? {
        val t = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}%]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || t.length > 100) return null
        val hasStatus = Regex("\\b(what|whats|what's|tell|show|check|kitna|kitni|kitne|batao|bata|status|how|much|free|available|current|abhi|kya|is|are)\\b").containsMatchIn(t)
        val battery = Regex("\\b(battery|charge|charging|charging|बैटरी|चार्ज)\\b").containsMatchIn(t)
        val time = Regex("\\b(time|clock|samay|waqt|baje)\\b").containsMatchIn(t)
        val date = Regex("\\b(date|today|tareekh|tarikh|din|day)\\b").containsMatchIn(t)
        val storage = Regex("\\b(storage|space|memory|rom|internal|सटोरज)\\b").containsMatchIn(t) &&
            !Regex("\\b(ram|रैम)\\b").containsMatchIn(t)
        val memory = Regex("\\b(ram|memory|रैम)\\b").containsMatchIn(t)
        val temperature = Regex("\\b(temperature|temp|hot|heat|garam|तापमान)\\b").containsMatchIn(t) &&
            (battery || hasStatus)
        val network = Regex("\\b(internet|network|wifi|wi fi|wi-fi|mobile data|connection|connected)\\b").containsMatchIn(t)
        if (temperature) return Kind.TEMPERATURE
        if (network && (hasStatus || t in setOf("internet", "network", "wifi", "wi fi", "wi-fi", "mobile data"))) return Kind.NETWORK
        if (battery && (hasStatus || t in setOf("battery", "battery status", "battery level", "charge", "charging")) && !time && !date && !storage && !memory) return Kind.BATTERY
        if (time && !date && !battery) return Kind.TIME
        if (date && !time && !battery) return Kind.DATE
        if (storage && !memory && hasStatus) return Kind.STORAGE
        if (memory && hasStatus) return Kind.MEMORY
        if (battery && time || battery && date || hasStatus && Regex("\\b(phone|device|system) status\\b").containsMatchIn(t)) return Kind.SUMMARY
        return null
    }

    fun handle(raw: String): String? {
        val kind = classify(raw) ?: return null
        val ctx = JarvisApp.app
        return when (kind) {
            Kind.BATTERY -> {
                val bm = ctx.getSystemService(BatteryManager::class.java)
                val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (pct < 0) "Battery level abhi available nahi hai."
                else "Battery $pct% hai${if (bm.isCharging) ", charging chal rahi hai" else ""}."
            }
            Kind.TIME -> "Abhi " + SimpleDateFormat("h:mm a", Locale("en", "IN")).format(Date()) + " baje hain."
            Kind.DATE -> "Aaj " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("en", "IN")).format(Date()) + " hai."
            Kind.STORAGE -> {
                val stat = StatFs(ctx.filesDir.absolutePath)
                val free = stat.availableBytes
                "Internal storage mein ${formatBytes(free)} free hai."
            }
            Kind.MEMORY -> {
                val am = ctx.getSystemService(ActivityManager::class.java)
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                "RAM mein ${formatBytes(mi.availMem)} available hai."
            }
            Kind.TEMPERATURE -> {
                val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
                if (tenths == Int.MIN_VALUE || tenths < 0) "Battery temperature abhi available nahi hai."
                else "Battery temperature ${"%.1f".format(Locale.ROOT, tenths / 10.0)} degree Celsius hai."
            }
            Kind.NETWORK -> {
                val cm = ctx.getSystemService(ConnectivityManager::class.java)
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                when {
                    caps == null -> "Phone internet se connected nahi hai."
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Phone Wi-Fi se connected hai."
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Phone mobile data se connected hai."
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Phone Ethernet se connected hai."
                    else -> "Phone network se connected hai."
                }
            }
            Kind.SUMMARY -> Device.status()
        }
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) "${"%.1f".format(Locale.ROOT, gb)} GB" else "${(bytes / (1024.0 * 1024.0)).toLong()} MB"
    }
}
