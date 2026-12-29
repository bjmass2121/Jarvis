package com.bhupendra.jarvis

import android.content.Context
import android.media.AudioManager

/** Cheap, instant snapshot of what the phone is doing, used to pick the right meaning of an ambiguous word. */
object AssistContext {
    private fun audio(): AudioManager? = try { JarvisApp.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager } catch (_: Exception) { null }

    fun callActive(): Boolean {
        val m = audio()?.mode ?: return false
        return m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE
    }

    fun musicPlaying(): Boolean = try { audio()?.isMusicActive == true } catch (_: Exception) { false }

    fun foregroundPkg(): String = try { JarvisAccessibility.instance?.currentPackage() ?: "" } catch (_: Exception) { "" }

    fun foregroundLabel(): String {
        val p = foregroundPkg()
        if (p.isBlank() || p == "unknown") return ""
        return try {
            val pm = JarvisApp.app.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString()
        } catch (_: Exception) { p }
    }

    fun onHomeOrJarvis(): Boolean {
        val p = foregroundPkg().lowercase()
        return p.isBlank() || p == "unknown" || p == JarvisApp.app.packageName.lowercase() || p.contains("launcher") || p.contains("systemui")
    }

    fun snapshot(): String {
        val parts = ArrayList<String>()
        val app = foregroundLabel()
        if (app.isNotBlank()) parts += "screen par app: $app"
        if (callActive()) parts += "call chal rahi hai/aa rahi hai"
        if (musicPlaying()) parts += "music/media baj raha hai"
        if (RecordState.active) parts += "recording chal rahi hai"
        return if (parts.isEmpty()) "koi khas activity nahi" else parts.joinToString("; ")
    }
}
