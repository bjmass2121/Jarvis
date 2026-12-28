package com.bhupendra.jarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Prefs.init(c)
        try { Reminders.rescheduleAll(c) } catch (_: Exception) { }
        try { AutomationRules.rescheduleTimed(c) } catch (_: Exception) { }
        try { AutomationRules.handleTrigger(c, "boot") } catch (_: Exception) { }
        try { HealthGuardian.startupCheck(c) } catch (_: Exception) { }
        if (Prefs.serviceWanted) JarvisService.start(c)
    }
}

/** Quick Settings tile: pull down notification shade and tap "Jarvis" to talk. */
class JarvisTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = if (JarvisService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; updateTile() }
    }
    override fun onClick() {
        Prefs.init(this)
        JarvisService.start(this, JarvisService.ACTION_LISTEN)
        qsTile?.apply { state = Tile.STATE_ACTIVE; updateTile() }
    }
}
