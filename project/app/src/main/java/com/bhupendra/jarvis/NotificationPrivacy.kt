package com.bhupendra.jarvis

import android.content.Context
import android.content.Intent

object NotificationPrivacy {
    private const val PREFS = "jarvis_notification_privacy"
    private const val FILTER_ENABLED = "filter_enabled"
    private const val ALLOWED = "allowed_packages"

    fun isFilterEnabled(c: Context): Boolean =
        c.getSharedPreferences(PREFS, 0).getBoolean(FILTER_ENABLED, false)

    fun allowedPackages(c: Context): Set<String> =
        c.getSharedPreferences(PREFS, 0).getStringSet(ALLOWED, emptySet())?.toSet() ?: emptySet()

    fun setAllowedPackages(c: Context, packages: Set<String>) {
        c.getSharedPreferences(PREFS, 0).edit().putStringSet(ALLOWED, packages.toSet()).apply()
    }

    fun setFilterEnabled(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(FILTER_ENABLED, enabled).apply()
    }

    fun accepts(c: Context, packageName: String): Boolean =
        !isFilterEnabled(c) || packageName in allowedPackages(c)

    fun launcherApps(c: Context): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pm = c.packageManager
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                val pkg = activity.packageName
                if (pkg == c.packageName) null else pkg to activity.loadLabel(pm).toString()
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
}
