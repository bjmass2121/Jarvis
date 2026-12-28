package com.bhupendra.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/** Lowers other audio while Jarvis listens, so music or video does not drown the command. */
object Duck {
    private var req: AudioFocusRequest? = null
    private fun am() = JarvisApp.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val owners = mutableSetOf<String>()
    @Synchronized fun on(owner: String = "listen") {
        owners.add(owner)
        try {
            if (Build.VERSION.SDK_INT < 26 || req != null) return
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener { }.build()
            if (am().requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) req = r
        } catch (_: Exception) {}
    }

    @Synchronized fun clearSpeech() {
        owners.filter { it.startsWith("speech:") }.forEach { off(it) }
    }

    @Synchronized fun off(owner: String = "listen") {
        owners.remove(owner)
        if (owners.isNotEmpty()) return
        try { if (Build.VERSION.SDK_INT >= 26) req?.let { am().abandonAudioFocusRequest(it) } } catch (_: Exception) {}
        req = null
    }
}
