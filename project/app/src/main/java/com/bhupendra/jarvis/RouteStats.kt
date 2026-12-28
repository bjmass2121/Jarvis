package com.bhupendra.jarvis

import org.json.JSONArray

data class RouteSnapshot(val local: Long, val ai: Long, val unknown: Long, val localLatencyMs: List<Long>) {
    val total: Long get() = local + ai + unknown
    val localPercent: Int get() = if (total == 0L) 0 else ((local * 100) / total).toInt()
    val averageLocalMs: Long get() = if (localLatencyMs.isEmpty()) 0 else localLatencyMs.average().toLong()
    val p95LocalMs: Long get() {
        if (localLatencyMs.isEmpty()) return 0
        val ordered = localLatencyMs.sorted()
        return ordered[((ordered.size * 95 + 99) / 100 - 1).coerceIn(0, ordered.lastIndex)]
    }
}

object RouteStats {
    private val lock = Any()
    private fun prefs() = JarvisApp.app.getSharedPreferences("jarvis_route_stats", 0)

    fun snapshot(): RouteSnapshot = synchronized(lock) {
        val p = prefs()
        val a = try { JSONArray(p.getString("local_ms", "[]")) } catch (_: Exception) { JSONArray() }
        val times = (0 until a.length()).mapNotNull { a.optLong(it, -1L).takeIf { value -> value >= 0 } }
        RouteSnapshot(p.getLong("local", 0), p.getLong("ai", 0), p.getLong("unknown", 0), times)
    }

    fun record(route: String, elapsedMs: Long) = synchronized(lock) {
        val p = prefs()
        val key = when {
            route.isBlank() -> "unknown"
            route.startsWith("AI", ignoreCase = true) -> "ai"
            else -> "local"
        }
        val edit = p.edit().putLong(key, p.getLong(key, 0) + 1)
        if (key == "local" && elapsedMs >= 0) {
            val old = try { JSONArray(p.getString("local_ms", "[]")) } catch (_: Exception) { JSONArray() }
            val next = JSONArray()
            val start = maxOf(0, old.length() - 99)
            for (i in start until old.length()) next.put(old.optLong(i))
            next.put(elapsedMs)
            edit.putString("local_ms", next.toString())
        }
        edit.apply()
    }

    fun speedReport(raw: String): String? {
        val q = Instant.normalized(raw).trim()
        if (!Regex("^(?:speed report|command speed|local speed|latency report|performance report)$").matches(q)) return null
        val s = snapshot()
        return if (s.localLatencyMs.isEmpty()) "Abhi local command timing record nahi hua."
        else "Recent ${s.localLatencyMs.size} local commands: average ${s.averageLocalMs} milliseconds, p95 ${s.p95LocalMs} milliseconds. Speech recognition aur Android ke baad ke animations is measurement mein shamil nahi."
    }

    fun reset() = synchronized(lock) {
        prefs().edit().clear().apply()
    }
}
