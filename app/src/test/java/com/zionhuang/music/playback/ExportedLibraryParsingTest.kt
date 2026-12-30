package com.zionhuang.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Filename/type rules shared by [LocalSyncUtil] (export) and [LibraryScanner] (restore). */
class ExportedLibraryParsingTest {

    @Test
    fun opusDownloadsAreSavedAsWebm() {
        assertEquals("webm" to "audio/webm", LocalSyncUtil.exportFileType("audio/webm"))
        assertEquals("webm" to "audio/webm", LocalSyncUtil.exportFileType("audio/webm; codecs=\"opus\""))
        assertEquals("ogg" to "audio/ogg", LocalSyncUtil.exportFileType("audio/ogg"))
        assertEquals("m4a" to "audio/mp4", LocalSyncUtil.exportFileType("audio/mp4"))
        assertEquals("m4a" to "audio/mp4", LocalSyncUtil.exportFileType(null))
    }

    @Test
    fun exportedNamesParseForEveryContainer() {
        val webm = LibraryScanner.parseExportedFileName("[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.webm")
        assertEquals("dQw4w9WgXcQ", webm?.youtubeId)
        assertEquals(listOf("Rick Astley"), webm?.artistNames)
        assertEquals("Never Gonna Give You Up", webm?.title)

        val m4a = LibraryScanner.parseExportedFileName("[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.m4a")
        assertEquals("Never Gonna Give You Up", m4a?.title)

        // Multiple artists are joined with ", " on export and split back into a list.
        val multi = LibraryScanner.parseExportedFileName("[kJQP7kiw5Fk] Luis Fonsi, Daddy Yankee - Despacito.webm")
        assertEquals(listOf("Luis Fonsi", "Daddy Yankee"), multi?.artistNames)

        // Extensions are matched case-insensitively.
        assertEquals("Never Gonna Give You Up", LibraryScanner.parseExportedFileName("[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.WEBM")?.title)
    }

    @Test
    fun olderAndAlternativeDownloadNamesRestore() {
        // Older builds saved no-artist songs as "[id] Title.ext".
        val noArtist = LibraryScanner.parseExportedFileName("[dQw4w9WgXcQ] Never Gonna Give You Up.m4a")
        assertEquals("dQw4w9WgXcQ", noArtist?.youtubeId)
        assertEquals("Never Gonna Give You Up", noArtist?.title)
        assertEquals(emptyList<String>(), noArtist?.artistNames)

        // yt-dlp/InterTune style: the id sits before the extension in brackets or parentheses.
        val trailing = LibraryScanner.parseExportedFileName("Rick Astley - Never Gonna Give You Up [dQw4w9WgXcQ].webm")
        assertEquals("Rick Astley", trailing?.artistNames?.single())
        assertEquals("Never Gonna Give You Up", trailing?.title)

        val parenthesized = LibraryScanner.parseExportedFileName("Never Gonna Give You Up (dQw4w9WgXcQ).opus")
        assertEquals("dQw4w9WgXcQ", parenthesized?.youtubeId)
        assertEquals("Never Gonna Give You Up", parenthesized?.title)

        val mka = LibraryScanner.parseExportedFileName("Never Gonna Give You Up [dQw4w9WgXcQ].mka")
        assertEquals("Never Gonna Give You Up", mka?.title)

        val bare = LibraryScanner.parseExportedFileName("dQw4w9WgXcQ.webm")
        assertEquals("dQw4w9WgXcQ", bare?.youtubeId)
        assertEquals("", bare?.title)
    }

    @Test
    fun lyricsFilesShareTheSongId() {
        assertEquals("dQw4w9WgXcQ", LibraryScanner.parseExportedLyricsId("[dQw4w9WgXcQ] Rick Astley - Never Gonna Give You Up.lrc"))
        assertNull(LibraryScanner.parseExportedLyricsId("not a song.lrc"))
        assertNull(LibraryScanner.parseExportedFileName("not a song.webm"))
        assertNull(LibraryScanner.parseExportedFileName("[tooShort] A - B.webm"))
    }
}
