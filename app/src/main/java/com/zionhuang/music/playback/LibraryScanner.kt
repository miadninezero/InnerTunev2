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
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Restores a library from the files [LocalSyncUtil] exported to `Download/InnerTune`.
 *
 * Each audio file is named `[<videoId>] <Artist> - <Title>.<ext>` (ext is m4a or webm, matching
 * the container); lyrics are the matching `.lrc`. Scanning inserts the songs into the database
 * (artists are reused by name), reads the duration from the file itself, points thumbnails at the
 * video's YouTube thumbnail, and asks [DownloadUtil]'s DownloadManager to pull the file back into
 * the download cache so it shows up under "Downloaded" and plays offline.
 */
@Singleton
class LibraryScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    private val downloadUtil: DownloadUtil
) {
    private val AUDIO_EXTENSIONS = setOf("m4a", "webm", "opus", "ogg", "mp3")

    suspend fun scanFolder(folderUri: Uri): Int = withContext(Dispatchers.IO) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(folderUri, flags)
        } catch (_: Exception) { }

        val rootDir = DocumentFile.fromTreeUri(context, folderUri)
            ?: return@withContext 0

        // The picker may land on Download instead of Download/InnerTune, so look one level down.
        val allFiles = rootDir.listFiles().toMutableList()
        rootDir.listFiles()
            .filter { it.isDirectory }
            .forEach { dir -> allFiles += dir.listFiles() }
        if (allFiles.isEmpty()) return@withContext 0

        val audioFiles = mutableListOf<Pair<ParsedLocalSong, DocumentFile>>()
        val lyricsMap = mutableMapOf<String, DocumentFile>()
        val seenIds = mutableSetOf<String>()

        for (docFile in allFiles) {
            val name = docFile.name ?: continue
            val lower = name.lowercase()
            when {
                lower.endsWith(".lrc") -> {
                    val ytId = parseExportedLyricsId(name) ?: continue
                    lyricsMap[ytId] = docFile
                }
                AUDIO_EXTENSIONS.any { lower.endsWith(".$it") } || docFile.type?.startsWith("audio/") == true -> {
                    // A file that carries an audio MIME but no extension still gets parsed as .m4a.
                    val parsed = parseExportedFileName(name) ?: parseExportedFileName("$name.m4a")
                    if (parsed != null && seenIds.add(parsed.youtubeId)) {
                        audioFiles.add(parsed to docFile)
                    }
                }
            }
        }

        var importedCount = 0

        for ((parsed, docFile) in audioFiles) {
            val songId = parsed.youtubeId
            val now = LocalDateTime.now()

            val duration = readDurationSeconds(docFile.uri)
            val thumbnailUrl = "https://i.ytimg.com/vi/$songId/hqdefault.jpg"
            val meta = MediaMetadata(
                id = songId,
                title = parsed.title,
                artists = parsed.artistNames.map { MediaMetadata.Artist(id = null, name = it) },
                duration = duration,
                thumbnailUrl = thumbnailUrl
            )

            val existing = database.song(songId).firstOrNull()
            if (existing == null) {
                // Inserts the song (marked as in the library), its artists (reusing artists
                // already known by name) and the song-artist maps.
                database.insert(meta) { it.copy(inLibrary = now) }
                importedCount++
            } else {
                // Re-importing only refreshes the library flag and fills metadata the song
                // lacked; anything the app already knows (title, artists, album) is kept.
                database.inLibrary(songId, now)
                val song = existing.song
                val newDuration = if (song.duration <= 0 && duration > 0) duration else song.duration
                val newThumbnail = song.thumbnailUrl ?: thumbnailUrl
                if (newDuration != song.duration || newThumbnail != song.thumbnailUrl) {
                    database.update(song.copy(duration = newDuration, thumbnailUrl = newThumbnail))
                }
            }

            // Insert lyrics if found
            val lrcDoc = lyricsMap[songId]
            if (lrcDoc != null) {
                try {
                    val lyricsStr = context.contentResolver.openInputStream(lrcDoc.uri)?.use { stream ->
                        stream.bufferedReader().readText()
                    }
                    if (!lyricsStr.isNullOrBlank()) {
                        database.upsert(LyricsEntity(id = songId, lyrics = lyricsStr))
                    }
                } catch (_: Exception) { }
            }

            // Register in ExoPlayer's download index so songs appear in the "Downloaded" filter.
            // We check if the song is already registered to avoid duplicates.
            val existingDownload = downloadUtil.downloads.first()[songId]
            if (existingDownload == null || existingDownload.state != Download.STATE_COMPLETED) {
                val downloadRequest = DownloadRequest.Builder(songId, songId.toUri())
                    .setCustomCacheKey(songId)
                    .setData(parsed.title.toByteArray())
                    .build()
                DownloadService.sendAddDownload(
                    context,
                    ExoDownloadService::class.java,
                    downloadRequest,
                    false
                )
            }
        }

        return@withContext importedCount
    }

    /** Duration in seconds straight from the file; -1 when its container cannot be parsed. */
    private fun readDurationSeconds(uri: Uri): Int = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 }?.let { (it / 1000).toInt() } ?: -1
        } finally {
            retriever.release()
        }
    }.getOrDefault(-1)

    internal data class ParsedLocalSong(
        val youtubeId: String,
        val artistNames: List<String>,
        val title: String
    )

    internal companion object {
        private val FILE_PATTERN = Regex(
            """^\[([A-Za-z0-9_-]{11})\] (.+?) - (.+?)\.(m4a|webm|opus|ogg|mp3)$""",
            RegexOption.IGNORE_CASE
        )
        private val LRC_ID_PATTERN = Regex("""^\[([A-Za-z0-9_-]{11})\]""")

        /** Parses `[<videoId>] <Artist> - <Title>.<ext>` (ext: m4a/webm/opus/ogg/mp3). */
        internal fun parseExportedFileName(filename: String): ParsedLocalSong? {
            val match = FILE_PATTERN.find(filename) ?: return null
            return ParsedLocalSong(
                youtubeId = match.groupValues[1],
                artistNames = match.groupValues[2].split(", ").map { it.trim() }.filter { it.isNotEmpty() },
                title = match.groupValues[3]
            )
        }

        /** Video id from a `.lrc` file named `[<videoId>] <Artist> - <Title>.lrc`. */
        internal fun parseExportedLyricsId(filename: String): String? =
            LRC_ID_PATTERN.find(filename)?.groupValues?.get(1)
    }
}
