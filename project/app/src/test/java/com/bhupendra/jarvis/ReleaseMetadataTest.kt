package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseMetadataTest {
    private val validHash = "a".repeat(64)
    private val validUrl = "https://github.com/bjmass2121/Jarvis/releases/download/v301/jarvis.apk"

    @Test fun acceptsValidGitHubReleaseAsset() {
        assertTrue(ReleaseMetadata.isValid(301L, validUrl, validHash))
    }

    @Test fun rejectsNonPositiveVersion() {
        assertFalse(ReleaseMetadata.isValid(0L, validUrl, validHash))
        assertFalse(ReleaseMetadata.isValid(-1L, validUrl, validHash))
    }

    @Test fun rejectsInvalidChecksum() {
        assertFalse(ReleaseMetadata.isValid(301L, validUrl, ""))
        assertFalse(ReleaseMetadata.isValid(301L, validUrl, "g".repeat(64)))
        assertFalse(ReleaseMetadata.isValid(301L, validUrl, "a".repeat(63)))
    }

    @Test fun rejectsNonHttpsAndUntrustedHosts() {
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("https://", "http://"), validHash))
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("github.com", "github.example.com"), validHash))
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("github.com", "evilgithub.com"), validHash))
    }

    @Test fun rejectsCredentialsAndCustomPorts() {
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("https://", "https://attacker@"), validHash))
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("github.com", "github.com:8443"), validHash))
    }

    @Test fun rejectsUnexpectedAssetPaths() {
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("/jarvis.apk", "/other.apk"), validHash))
        assertFalse(ReleaseMetadata.isValid(301L, validUrl.replace("/releases/download/", "/archive/"), validHash))
    }
}
