package com.bhupendra.jarvis

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle

/**
 * Home-button assistant gesture and earbuds' assistant button land here. It has no screen: it only starts Jarvis listening
 * (no need to say "Jarvis") and closes at once, so the full app never opens.
 */
class AssistActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        try { handle(intent) } catch (_: Exception) { }
        finish()
        overridePendingTransition(0, 0)
    }

    private fun handle(i: Intent?) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // microphone permission is needed once: open the app so it can ask
            startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val fromHeadset = i?.action == Intent.ACTION_VOICE_COMMAND || i?.action == "android.intent.action.VOICE_ASSIST" || i?.action == "android.speech.action.VOICE_SEARCH_HANDS_FREE"
        if (fromHeadset) routeToHeadsetMic()
        Prefs.serviceWanted = true
        JarvisService.start(this, JarvisService.ACTION_LISTEN)
    }

    /** Best effort: if earbuds are connected, listen through their microphone for this one command. */
    private fun routeToHeadsetMic() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val d = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 }
                if (d != null) am.setCommunicationDevice(d)
                JarvisApp.main.postDelayed({ try { am.clearCommunicationDevice() } catch (_: Exception) { } }, 30_000L)
            } else {
                @Suppress("DEPRECATION") run { if (am.isBluetoothScoAvailableOffCall) { am.startBluetoothSco(); am.isBluetoothScoOn = true } }
                JarvisApp.main.postDelayed({ try { @Suppress("DEPRECATION") run { am.isBluetoothScoOn = false; am.stopBluetoothSco() } } catch (_: Exception) { } }, 30_000L)
            }
        } catch (_: Exception) { }
    }
}
