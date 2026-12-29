package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseMetadataTest {
    private val validUrl = "https://github.com/bjmass2121/Jarvis/releases/download/v301/jarvis.apk"
    private val validSha = "a".repeat(64)

    @Test fun acceptsValidGitHubReleaseMetadata() {
        assertTrue(ReleaseMetadata.isValid(301, validUrl, validSha))
    }

    @Test fun rejectsMissingOrMalformedChecksum() {
        assertFalse(ReleaseMetadata.isValid(301, validUrl, ""))
        assertFalse(ReleaseMetadata.isValid(301, validUrl, "a".repeat(63)))
        assertFalse(ReleaseMetadata.isValid(301, validUrl, "g".repeat(64)))
    }

    @Test fun rejectsInvalidVersionCodes() {
        assertFalse(ReleaseMetadata.isValid(0, validUrl, validSha))
        assertFalse(ReleaseMetadata.isValid(-1, validUrl, validSha))
    }

    @Test fun rejectsNonHttpsAndUntrustedHosts() {
        assertFalse(ReleaseMetadata.isValid(301, validUrl.replace("https://", "http://"), validSha))
        assertFalse(ReleaseMetadata.isValid(301, validUrl.replace("github.com", "evil.example"), validSha))
        assertFalse(ReleaseMetadata.isValid(301, validUrl.replace("github.com", "github.com.evil.example"), validSha))
    }

    @Test fun rejectsUnexpectedReleaseAssetPaths() {
        assertFalse(ReleaseMetadata.isValid(301, "https://github.com/bjmass2121/Jarvis/archive/refs/heads/main.zip", validSha))
        assertFalse(ReleaseMetadata.isValid(301, "https://github.com/bjmass2121/Jarvis/releases/download/v301/other.apk", validSha))
        assertFalse(ReleaseMetadata.isValid(301, "https://user@github.com/bjmass2121/Jarvis/releases/download/v301/jarvis.apk", validSha))
    }
}
