package com.zionhuang.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportCleanupTest {

    @Test
    fun removesNumberedDuplicateAndKeepsOriginal() {
        val original = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm"
        val duplicate = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up (1).webm"
        val plan = LocalSyncUtil.planDuplicateDeletion(
            listOf(
                LocalSyncUtil.ExportedName(original, 3_000_000),
                LocalSyncUtil.ExportedName(duplicate, 3_000_000),
            )
        )
        assertEquals(setOf(duplicate), plan)
    }

    @Test
    fun keepsLargestAcrossExtensions() {
        val old = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.m4a"
        val fresh = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm"
        val plan = LocalSyncUtil.planDuplicateDeletion(
            listOf(
                LocalSyncUtil.ExportedName(old, 2_000_000),
                LocalSyncUtil.ExportedName(fresh, 3_000_000),
            )
        )
        assertEquals(setOf(old), plan)
    }

    @Test
    fun dedupesLyricsSeparatelyFromAudio() {
        val audio = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm"
        val lrc = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.lrc"
        val lrcDuplicate = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up (1).lrc"
        val plan = LocalSyncUtil.planDuplicateDeletion(
            listOf(
                LocalSyncUtil.ExportedName(audio, 3_000_000),
                LocalSyncUtil.ExportedName(lrc, 1_200),
                LocalSyncUtil.ExportedName(lrcDuplicate, 1_200),
            )
        )
        assertEquals(setOf(lrcDuplicate), plan)
    }

    @Test
    fun leavesDifferentSongsAlone() {
        val plan = LocalSyncUtil.planDuplicateDeletion(
            listOf(
                LocalSyncUtil.ExportedName("[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm", 3_000_000),
                LocalSyncUtil.ExportedName("[kJQP7kiw5Fk] Luis Fonsi - Despacito.webm", 3_000_000),
                LocalSyncUtil.ExportedName("notes.txt", 100),
            )
        )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun detectsMediaStoreCollisionRename() {
        val name = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm"
        assertTrue(LocalSyncUtil.isAutoRenamedName(name, "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up (1).webm"))
        assertTrue(LocalSyncUtil.isAutoRenamedName(name, "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up (12).webm"))
    }

    @Test
    fun ignoresNonCollisionNames() {
        val name = "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm"
        assertTrue(!LocalSyncUtil.isAutoRenamedName(name, name))
        assertTrue(!LocalSyncUtil.isAutoRenamedName(name, "[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.m4a"))
        assertTrue(!LocalSyncUtil.isAutoRenamedName(name, "[dQw4w9WgXcQ] Rick Astley - Other Song (1).webm"))
        assertTrue(!LocalSyncUtil.isAutoRenamedName(name, null))
    }
}
