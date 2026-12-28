package com.bhupendra.jarvis

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Small panel opened from the notification's "Mode" button: start or stop auto modes with a tap, without speaking. */
class ModeSheetActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        fun head(s: String) = root.addView(TextView(this).apply { text = s; textSize = 18f; setPadding(0, pad, 0, pad / 2) })

        fun row(label: String, cmd: String) = root.addView(Button(this).apply {
            text = label
            setOnClickListener {
                val r = try { AutoMode.tryHandle(cmd) } catch (e: Exception) { null }
                Toast.makeText(this@ModeSheetActivity, r ?: "Ye command nahi chali.", Toast.LENGTH_SHORT).show()
                if (r != null && AutoMode.running()) finish()
            }
        })

        head("Jarvis Modes")
        head("Continue Mode (lagatar sunna)")
        root.addView(Button(this).apply {
            fun refresh() { text = if (Prefs.continueMode) "Continue Mode: ON  (band karne ke liye dabayein)" else "Continue Mode: OFF  (chalu karne ke liye dabayein)" }
            refresh()
            setOnClickListener {
                Prefs.continueMode = !Prefs.continueMode
                try { startService(android.content.Intent(this@ModeSheetActivity, JarvisService::class.java)) } catch (_: Exception) { }
                refresh()
                Toast.makeText(this@ModeSheetActivity, if (Prefs.continueMode) "Continue mode chalu. 'Jarvis ...' bolkar command dijiye." else "Continue mode band.", Toast.LENGTH_SHORT).show()
            }
        })
        head("Auto Scroll / Swipe (har second)")
        row("Scroll Up", "auto scroll up mode on")
        row("Scroll Down", "auto scroll down mode on")
        row("Swipe Left", "auto swipe left mode on")
        row("Swipe Right", "auto swipe right mode on")
        head("Auto Reel / Shorts / Video (video khatam hone par)")
        row("Reel Up", "auto reel up mode on")
        row("Reel Down", "auto reel down mode on")
        row("Reel Left", "auto reel left mode on")
        row("Reel Right", "auto reel right mode on")
        head("Rokne ke liye")
        row("Stop Auto Mode", "auto scroll mode off")
        row("Ad Skip On / Off", "auto skip off")

        setContentView(ScrollView(this).apply { addView(root) })
    }
}
