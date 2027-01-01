package com.zionhuang.music.playback

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import com.zionhuang.music.db.MusicDatabase
import com.zionhuang.music.db.entities.LyricsEntity
import com.zionhuang.music.models.MediaMetadata
import com.zionhuang.music.utils.LogBuffer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Restores a library from audio files the app exported earlier to `Download/InnerTune`.
 *
 * Current exports are named `[<videoId>] <Artist> - <Title>.<ext>`, but older builds and other
 * downloaders used variations such as `[id] <Title>.m4a`, `<Artist> - <Title> [id].m4a`,
 * `(id).opus`, `.mka` files, and nested folders. Any audio file carrying an 11-character video id
 * is accepted; title/artist fall back to the file's tags. Scanning inserts the songs into the
 * database (artists are reused by name), reads duration/thumbnail metadata, remembers the SAF
 * document so the existing file can be used offline, and asks the DownloadManager to bring it
 * into the download cache so it shows up under "Downloaded".
 */
@Singleton
class LibraryScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    private val downloadUtil: DownloadUtil
) {
    suspend fun scanFolder(
        folderUri: Uri,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(folderUri, flags)
        } catch (_: Exception) {
            // Some providers (SD cards, read-only cloud folders) only grant read access.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    folderUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        RestoredLibrarySources.putFolder(context, folderUri)

        val rootDir = DocumentFile.fromTreeUri(context, folderUri)
            ?: return@withContext 0

        // Pick a whole tree (e.g. Download) as well as Download/InnerTune itself, and tolerate
        // older exports that were placed in nested folders or a Music/InnerTune directory.
        val allFiles = mutableListOf<DocumentFile>()
        collectFiles(rootDir, 0, allFiles)
        if (allFiles.isEmpty()) return@withContext 0

        val audioFiles = mutableListOf<Pair<ParsedLocalSong, DocumentFile>>()
        val lyricsMap = mutableMapOf<String, DocumentFile>()
        val seenIds = mutableSetOf<String>()
        var unrecognizedAudio = 0

        for (docFile in allFiles) {
            val name = docFile.name ?: continue
            val lower = name.lowercase()
            when {
                lower.endsWith(".lrc") -> {
                    val ytId = parseExportedLyricsId(name) ?: continue
                    lyricsMap[ytId] = docFile
                }
                isAudioFile(lower, docFile.type) -> {
                    val parsed = parseExportedFileName(name)
                    if (parsed != null) {
                        if (seenIds.add(parsed.youtubeId)) {
                            audioFiles.add(parsed to docFile)
                        }
                    } else {
                        unrecognizedAudio++
                    }
                }
            }
        }

        var failedCount = 0
        val prepared = ArrayList<PreparedSong>(audioFiles.size)
        onProgress(0, audioFiles.size)

        // Phase 1: probe the files and read lyrics outside any DB transaction. File I/O is the
        // slow part; holding a write transaction across it would block the rest of the app.
        for ((index, pair) in audioFiles.withIndex()) {
            val (parsed, docFile) = pair
            val songId = parsed.youtubeId
            try {
                val probe = probeAudioFile(docFile.uri)
                val title = parsed.title.ifBlank { probe.title ?: songId }
                val artists = parsed.artistNames.ifEmpty { probe.artistNames }
                val duration = if (probe.duration > 0) probe.duration else -1
                val lyrics = lyricsMap[songId]?.let { lrcDoc ->
                    try {
                        context.contentResolver.openInputStream(lrcDoc.uri)?.use { stream ->
                            stream.bufferedReader().readText()
                        }
                    } catch (_: Exception) {
                        null
                    }
                }?.takeIf { it.isNotBlank() }
                prepared.add(
                    PreparedSong(
                        parsed = parsed,
                        docFile = docFile,
                        title = title,
                        artists = artists,
                        duration = duration,
                        lyrics = lyrics,
                        now = LocalDateTime.now()
                    )
                )
            } catch (e: Exception) {
                failedCount++
                LogBuffer.appendToLiveFile(
                    context,
                    "LibraryScanner",
                    "W",
                    "Could not restore $songId (${docFile.name})",
                    e
                )
            }
            onProgress(index + 1, audioFiles.size)
        }

        // Phase 2: write every song in a single transaction (one commit instead of thousands).
        var restoredCount = 0
        val restoredIds = HashSet<String>()
        database.transactionBlocking {
            // Look existing songs up in batches (SQLite's bind limit is 999 variables).
            val existingById = prepared.asSequence()
                .map { it.parsed.youtubeId }
                .distinct()
                .chunked(EXISTING_LOOKUP_CHUNK)
                .flatMap { songsByIds(it) }
                .associateBy { it.id }

            for (p in prepared) {
                val songId = p.parsed.youtubeId
                val thumbnailUrl = "https://i.ytimg.com/vi/$songId/hqdefault.jpg"
                try {
                    val existing = existingById[songId]
                    if (existing == null) {
                        // Inserts the song (marked as in the library), its artists (reusing
                        // artists already known by name) and the song-artist maps.
                        val meta = MediaMetadata(
                            id = songId,
                            title = p.title,
                            artists = p.artists.map { MediaMetadata.Artist(id = null, name = it) },
                            duration = p.duration,
                            thumbnailUrl = thumbnailUrl
                        )
                        insert(meta) { it.copy(inLibrary = p.now) }
                    } else {
                        // Re-importing refreshes the library flag and fills metadata the song
                        // lacked; anything the app already knows is kept.
                        inLibrary(songId, p.now)
                        val newTitle = if (existing.title.isBlank()) p.title else existing.title
                        val newDuration = if (existing.duration <= 0 && p.duration > 0) p.duration else existing.duration
                        val newThumbnail = existing.thumbnailUrl ?: thumbnailUrl
                        if (newTitle != existing.title || newDuration != existing.duration || newThumbnail != existing.thumbnailUrl) {
                            update(
                                existing.copy(
                                    title = newTitle,
                                    duration = newDuration,
                                    thumbnailUrl = newThumbnail
                                )
                            )
                        }
                    }

                    p.lyrics?.let { lyricsStr ->
                        upsert(LyricsEntity(id = songId, lyrics = lyricsStr))
                    }

                    // Keep the document URI so playback/download can read the user's existing
                    // file even though MediaStore does not expose files from a previous install.
                    RestoredLibrarySources.put(context, songId, p.docFile.uri)

                    restoredIds.add(songId)
                    restoredCount++
                } catch (e: Exception) {
                    failedCount++
                    LogBuffer.appendToLiveFile(
                        context,
                        "LibraryScanner",
                        "W",
                        "Could not restore $songId (${p.docFile.name})",
                        e
                    )
                }
            }
        }

        // Phase 3: register the restored files in ExoPlayer's download index in-process (no
        // broadcast per song) and start the download service once for all of them. A failure
        // here must not lose the DB restore.
        runCatching {
            val existingDownloads = downloadUtil.downloads.first()
            var added = 0
            for (p in prepared) {
                val songId = p.parsed.youtubeId
                if (songId !in restoredIds) continue
                val existingDownload = existingDownloads[songId]
                if (existingDownload?.state == Download.STATE_COMPLETED) continue
                val downloadRequest = DownloadRequest.Builder(songId, songId.toUri())
                    .setCustomCacheKey(songId)
                    .setData(p.title.toByteArray())
                    .build()
                runCatching { downloadUtil.downloadManager.addDownload(downloadRequest) }
                    .onSuccess { added++ }
                    .onFailure { e ->
                        LogBuffer.appendToLiveFile(
                            context,
                            "LibraryScanner",
                            "W",
                            "Could not register download for $songId",
                            e
                        )
                    }
            }
            if (added > 0) {
                // One service start runs every queued download and shows the progress notification.
                DownloadService.sendResumeDownloads(
                    context,
                    ExoDownloadService::class.java,
                    false
                )
            }
        }.onFailure { e ->
            LogBuffer.appendToLiveFile(
                context,
                "LibraryScanner",
                "W",
                "Could not register ${prepared.size} restored downloads",
                e
            )
        }

        LogBuffer.appendToLiveFile(
            context,
            "LibraryScanner",
            "I",
            "Restore finished: $restoredCount restored, $failedCount failed, $unrecognizedAudio unrecognized audio files"
        )
        restoredCount
    }

    /** Everything needed to write one restored song, collected before the DB transaction. */
    private data class PreparedSong(
        val parsed: ParsedLocalSong,
        val docFile: DocumentFile,
        val title: String,
        val artists: List<String>,
        val duration: Int,
        val lyrics: String?,
        val now: LocalDateTime
    )

    private fun collectFiles(dir: DocumentFile, depth: Int, out: MutableList<DocumentFile>) {
        if (depth > MAX_SCAN_DEPTH) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (child.isDirectory) {
                collectFiles(child, depth + 1, out)
            } else {
                out.add(child)
            }
        }
    }

    private fun isAudioFile(lowerName: String, mimeType: String?): Boolean {
        if (AUDIO_EXTENSIONS.any { lowerName.endsWith(".$it") }) return true
        return mimeType?.startsWith("audio/") == true || mimeType == "application/ogg"
    }

    private data class AudioProbe(
        val duration: Int = -1,
        val title: String? = null,
        val artistNames: List<String> = emptyList()
    )

    /** Duration and tags straight from the file; defaults when the container cannot be parsed. */
    private fun probeAudioFile(uri: Uri): AudioProbe = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            fun value(key: Int) = retriever.extractMetadata(key)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val duration = value(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let { (it / 1000).toInt() }
                ?: -1
            val title = value(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artistNames = (value(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: value(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                ?.split(',', ';')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            AudioProbe(duration = duration, title = title, artistNames = artistNames)
        } finally {
            retriever.release()
        }
    }.getOrDefault(AudioProbe())

    internal data class ParsedLocalSong(
        val youtubeId: String,
        val artistNames: List<String>,
        val title: String
    )

    internal companion object {
        private const val MAX_SCAN_DEPTH = 3
        private const val EXISTING_LOOKUP_CHUNK = 500

        private val AUDIO_EXTENSIONS = setOf(
            "m4a", "webm", "opus", "ogg", "oga", "mp3", "mp4", "m4b", "aac", "flac", "wav", "mka"
        )

        private val BRACKET_ID_PATTERN = Regex("""\[([A-Za-z0-9_-]{11})\]""")
        private val PAREN_ID_PATTERN = Regex("""\(([A-Za-z0-9_-]{11})\)""")
        private val SEPARATORS = listOf(" - ", " – ", " — ")

        /**
         * Parses any of the filename shapes used by current and older downloads:
         * `[id] Artist - Title.ext`, `[id] Title.ext`, `Artist - Title [id].ext`,
         * `Title (id).ext`, and the `.mka`/`.opus` variants. Returns null when the name carries
         * no 11-character video id.
         */
        internal fun parseExportedFileName(filename: String): ParsedLocalSong? {
            val dot = filename.lastIndexOf('.')
            val extension = if (dot > 0) filename.substring(dot + 1).lowercase() else ""
            val base = if (extension in AUDIO_EXTENSIONS) filename.substring(0, dot) else filename

            val bracketedId = BRACKET_ID_PATTERN.find(base) ?: PAREN_ID_PATTERN.find(base)
            val bareId = if (bracketedId == null && base.trim().matches(Regex("[A-Za-z0-9_-]{11}"))) {
                base.trim()
            } else {
                null
            }
            val idMatch = bracketedId ?: return bareId?.let {
                ParsedLocalSong(youtubeId = it, artistNames = emptyList(), title = "")
            }
            val youtubeId = idMatch.groupValues[1]
            var rest = base.removeRange(idMatch.range).trim()
            rest = rest.trim('-', '–', '—').trim()

            val separator = SEPARATORS.firstOrNull { rest.contains(it) }
            val artistNames: List<String>
            val title: String
            if (separator != null) {
                val (artistPart, titlePart) = rest.split(separator, limit = 2)
                artistNames = artistPart.split(", ")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                title = titlePart.trim()
            } else {
                artistNames = emptyList()
                title = rest
            }

            return ParsedLocalSong(
                youtubeId = youtubeId,
                artistNames = artistNames,
                title = title
            )
        }

        /** Video id from a `.lrc` file named `[<videoId>] <Artist> - <Title>.lrc`. */
        internal fun parseExportedLyricsId(filename: String): String? =
            (BRACKET_ID_PATTERN.find(filename) ?: PAREN_ID_PATTERN.find(filename))
                ?.groupValues
                ?.get(1)
    }
}
