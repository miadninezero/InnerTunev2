package com.zionhuang.music.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun normalizesReleaseTags() {
        assertEquals("0.5.12", Updater.normalizeVersion("v0.5.12"))
        assertEquals("0.5.12", Updater.normalizeVersion(" 0.5.12 "))
        assertEquals("0.5.12", Updater.normalizeVersion("v0.5.12-beta.1"))
        assertEquals("0.5.14", Updater.normalizeVersion("InnerTune v0.5.14"))
        assertEquals("", Updater.normalizeVersion("nightly"))
    }

    @Test
    fun detectsNewerVersionsNumerically() {
        assertTrue(Updater.isNewerVersion("0.5.12", "0.5.11"))
        assertTrue(Updater.isNewerVersion("0.5.10", "0.5.9"))
        assertTrue(Updater.isNewerVersion("0.6", "0.5.11"))
        assertTrue(Updater.isNewerVersion("v1.0.0", "0.5.11"))
        assertTrue(Updater.isNewerVersion("InnerTune v0.5.15", "0.5.14"))
    }

    @Test
    fun sameOrOlderIsNotNewer() {
        assertFalse(Updater.isNewerVersion("0.5.11", "0.5.11"))
        assertFalse(Updater.isNewerVersion("v0.5.11", "0.5.11"))
        assertFalse(Updater.isNewerVersion("0.5.9", "0.5.11"))
        assertFalse(Updater.isNewerVersion("", "0.5.11"))
        assertFalse(Updater.isNewerVersion("nightly", "0.5.11"))
        assertFalse(Updater.isNewerVersion("0.5.14", "0.5.14"))
    }

    private fun asset(name: String) = Updater.UpdateAsset(name, "https://example.invalid/$name", 1L)

    @Test
    fun selectsApkForPreferredAbi() {
        val assets = listOf(
            asset("InnerTune-0.5.18-arm64-v8a.apk"),
            asset("InnerTune-0.5.18-armeabi-v7a.apk"),
            asset("InnerTune-0.5.18-x86_64.apk"),
        )
        assertEquals(
            "InnerTune-0.5.18-arm64-v8a.apk",
            Updater.selectApkAsset(assets, listOf("arm64-v8a", "armeabi-v7a"))?.name
        )
        assertEquals(
            "InnerTune-0.5.18-armeabi-v7a.apk",
            Updater.selectApkAsset(assets, listOf("armeabi-v7a"))?.name
        )
        assertEquals(
            "InnerTune-0.5.18-x86_64.apk",
            Updater.selectApkAsset(assets, listOf("x86_64"))?.name
        )
        assertEquals(
            "app-arm64-v8a-release.apk",
            Updater.selectApkAsset(listOf(asset("app-arm64-v8a-release.apk")), listOf("arm64-v8a"))?.name
        )
    }

    @Test
    fun fallsBackToUniversalApkAndFailsCleanly() {
        assertEquals(
            "app-release.apk",
            Updater.selectApkAsset(listOf(asset("app-release.apk")), listOf("mips"))?.name
        )
        assertEquals(
            null,
            Updater.selectApkAsset(listOf(asset("InnerTune-0.5.18-arm64-v8a.apk")), listOf("mips"))
        )
        assertEquals(null, Updater.selectApkAsset(emptyList(), listOf("arm64-v8a")))
    }
}
