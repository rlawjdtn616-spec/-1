package com.quickcall.manager.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkUpdaterTest {

    @Test
    fun parseSourceInput_acceptsGitHubRepoShorthand() {
        val parsed = ApkUpdater.parseSourceInput("owner-name/quickcall-manager")
        assertTrue(parsed is ApkUpdater.ParsedSource.GitHubRepo)
        val gh = parsed as ApkUpdater.ParsedSource.GitHubRepo
        assertEquals("owner-name", gh.owner)
        assertEquals("quickcall-manager", gh.repo)
    }

    @Test
    fun parseSourceInput_acceptsGitHubUrl() {
        val parsed = ApkUpdater.parseSourceInput("https://github.com/acme/quickcall.git")
        assertTrue(parsed is ApkUpdater.ParsedSource.GitHubRepo)
        val gh = parsed as ApkUpdater.ParsedSource.GitHubRepo
        assertEquals("acme", gh.owner)
        assertEquals("quickcall", gh.repo)
    }

    @Test
    fun parseSourceInput_rejectsPlainHttp() {
        assertNull(ApkUpdater.parseSourceInput("http://example.com"))
    }

    @Test
    fun isRemoteNewer_prefersVersionCodeThenSemVer() {
        assertTrue(ApkUpdater.isRemoteNewer("1.8.2", 11, "1.8.3", 12))
        assertFalse(ApkUpdater.isRemoteNewer("1.8.3", 12, "1.7.0", 8))
        assertTrue(ApkUpdater.isRemoteNewer("1.8.3", 0, "1.9.0", 0))
        assertFalse(ApkUpdater.isRemoteNewer("1.8.3", 0, "1.8.3", 0))
    }

    @Test
    fun sanitizeFilename_preventsTraversal() {
        assertEquals("app-debug.apk", ApkUpdater.sanitizeFilename("../../app-debug.apk"))
        assertEquals("latest_build.apk", ApkUpdater.sanitizeFilename("latest build"))
    }

    @Test
    fun bytesToHex_formatsLowercaseHex() {
        assertEquals("000aff", ApkUpdater.bytesToHex(byteArrayOf(0x00, 0x0A, 0xFF.toByte())))
    }
}
