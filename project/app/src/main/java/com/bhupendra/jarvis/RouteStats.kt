package com.bhupendra.jarvis

data class RouteSnapshot(val local: Long, val ai: Long, val unknown: Long) {
    val total: Long get() = local + ai + unknown
    val localPercent: Int get() = if (total == 0L) 0 else ((local * 100) / total).toInt()
}

object RouteStats {
    private val lock = Any()
    private fun prefs() = JarvisApp.app.getSharedPreferences("jarvis_route_stats", 0)

    fun snapshot(): RouteSnapshot = synchronized(lock) {
        val p = prefs()
        RouteSnapshot(p.getLong("local", 0), p.getLong("ai", 0), p.getLong("unknown", 0))
    }

    fun record(route: String) = synchronized(lock) {
        val p = prefs()
        val key = when {
            route.isBlank() -> "unknown"
            route == "AI/internet se" || route.startsWith("AI +", ignoreCase = true) -> "ai"
            else -> "local"
        }
        p.edit().putLong(key, p.getLong(key, 0) + 1).apply()
    }

    fun reset() = synchronized(lock) {
        prefs().edit().clear().apply()
    }
}
