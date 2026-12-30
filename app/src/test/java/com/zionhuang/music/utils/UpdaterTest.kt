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
    }

    @Test
    fun detectsNewerVersionsNumerically() {
        assertTrue(Updater.isNewerVersion("0.5.12", "0.5.11"))
        assertTrue(Updater.isNewerVersion("0.5.10", "0.5.9"))
        assertTrue(Updater.isNewerVersion("0.6", "0.5.11"))
        assertTrue(Updater.isNewerVersion("v1.0.0", "0.5.11"))
    }

    @Test
    fun sameOrOlderIsNotNewer() {
        assertFalse(Updater.isNewerVersion("0.5.11", "0.5.11"))
        assertFalse(Updater.isNewerVersion("v0.5.11", "0.5.11"))
        assertFalse(Updater.isNewerVersion("0.5.9", "0.5.11"))
        assertFalse(Updater.isNewerVersion("", "0.5.11"))
        assertFalse(Updater.isNewerVersion("nightly", "0.5.11"))
    }
}
