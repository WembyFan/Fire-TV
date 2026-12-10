package com.glassdock.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {

    @Test
    fun parseHandlesPrefixesAndPreReleases() {
        assertEquals(UpdateVersion.SemVer(1, 2, 0), UpdateVersion.parse("v1.2.0"))
        assertEquals(UpdateVersion.SemVer(2, 0, 5), UpdateVersion.parse("V2.0.5"))
        assertEquals(UpdateVersion.SemVer(1, 3, 0), UpdateVersion.parse("1.3"))
        assertEquals(
            UpdateVersion.SemVer(1, 2, 0, "dev.42"),
            UpdateVersion.parse("1.2.0-dev.42")
        )
        assertNull(UpdateVersion.parse(""))
        assertNull(UpdateVersion.parse("not-a-version"))
    }

    @Test
    fun isNewerComparesSemVerCorrectly() {
        assertTrue(UpdateVersion.isNewer("v1.2.0", "1.1.0"))
        assertTrue(UpdateVersion.isNewer("v2.0.0", "1.9.9"))
        assertTrue(UpdateVersion.isNewer("v1.2.1", "1.2.0"))
        assertTrue(UpdateVersion.isNewer("v1.2.0", "1.2.0-dev.5"))
        assertTrue(UpdateVersion.isNewer("1.2.0-beta.2", "1.2.0-beta.1"))

        assertFalse(UpdateVersion.isNewer("v1.2.0", "1.2.0"))
        assertFalse(UpdateVersion.isNewer("v1.1.9", "1.2.0"))
        assertFalse(UpdateVersion.isNewer("1.2.0-dev.1", "1.2.0"))
    }

    @Test
    fun parseSha256ExtractsValidHexDigests() {
        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
        assertEquals(hash, UpdateVersion.parseSha256("sha256:$hash"))
        assertEquals(hash, UpdateVersion.parseSha256("${hash.uppercase()}  app-release.apk"))
        assertNull(UpdateVersion.parseSha256("short-hash"))
        assertNull(UpdateVersion.parseSha256(null))
    }
}
