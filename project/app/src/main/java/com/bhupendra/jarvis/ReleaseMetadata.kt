package com.bhupendra.jarvis

import java.net.URI

/**
 * Validates release metadata before the updater trusts its download location or checksum.
 * Release APKs are published as GitHub release assets and must carry a complete SHA-256.
 */
internal object ReleaseMetadata {
    fun isValid(versionCode: Long, apkUrl: String, sha256: String): Boolean {
        if (versionCode <= 0L) return false
        if (!sha256.matches(Regex("^[0-9a-fA-F]{64}$"))) return false
        return try {
            val uri = URI(apkUrl)
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals("github.com", ignoreCase = true) &&
                uri.userInfo == null && uri.port == -1 &&
                uri.path.orEmpty().matches(Regex("^/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/[^/]+/jarvis\\.apk$"))
        } catch (_: Exception) {
            false
        }
    }
}
