package com.bhupendra.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps the process alive while a project is being built, so the work does not stop when the app is closed or you go to another chat.
 * If the system still kills it, the job is written down and carries on the next time the service or the app starts.
 */
class BuilderService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); up = true }
    override fun onDestroy() { up = false; super.onDestroy() }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Jarvis Builder (kaam chal raha hai)", NotificationManager.IMPORTANCE_LOW))
        val n = notif(this, "Jarvis kaam kar raha hai...")
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        if (i == null) Thread {
            val n2 = try { JobCenter.resumeInterrupted() } catch (_: Exception) { 0 }
            if (n2 == 0) stopSelf()
        }.start()
        return START_STICKY
    }

    companion object {
        const val ID = 7421
        const val CH = "builder_fg"
        @Volatile var up = false
        private var lastUpdate = 0L

        fun notif(c: Context, text: String): Notification {
            val open = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(c, 7421, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Builder(c, CH).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Jarvis Builder").setContentText(text).setOngoing(true).setContentIntent(pi).build()
        }

        fun ensure() { val a = JarvisApp.app; if (!up) a.startForegroundService(Intent(a, BuilderService::class.java)) }
        fun stop() { val a = JarvisApp.app; a.stopService(Intent(a, BuilderService::class.java)) }
        fun update(text: String) {
            if (!up) return
            val now = System.currentTimeMillis(); if (now - lastUpdate < 1200) return; lastUpdate = now
            try { JarvisApp.app.getSystemService(NotificationManager::class.java).notify(ID, notif(JarvisApp.app, text.take(90))) } catch (_: Exception) { }
        }
    }
}
