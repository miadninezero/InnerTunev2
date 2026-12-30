package com.zionhuang.music.playback

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import com.zionhuang.music.db.MusicDatabase
import com.zionhuang.music.db.entities.FormatEntity
import com.zionhuang.music.db.entities.LyricsEntity
import com.zionhuang.music.di.DownloadCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Mirrors finished downloads into the public `Download/InnerTune` folder so the library survives
 * an uninstall and can be restored with [LibraryScanner].
 *
 * Files are named `[<videoId>] <Artist> - <Title>.<ext>`, where the extension and MediaStore MIME
 * type follow the downloaded format: `.m4a` / `audio/mp4` for AAC (itag 139/140) or `.webm` /
 * `audio/webm` for Opus (itag 249/250/251). Lyrics the app has are written next to the audio as
 * `.lrc`.
 */
@Singleton
class LocalSyncUtil @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    @DownloadCache private val downloadCache: SimpleCache
) {
    // Use the exact relative path Android uses in MediaStore (no leading slash, trailing slash required)
    private val RELATIVE_PATH = "Download/InnerTune/"

    suspend fun exportDownloadToMediaStore(songId: String) = withContext(Dispatchers.IO) {
        val restoredSource = RestoredLibrarySources.get(context, songId)
        if (restoredSource != null) {
            if (RestoredLibrarySources.isReadable(context, restoredSource)) {
                // The restored file already lives in the user's folder; don't delete or rewrite
                // it (and don't relabel it with the format YouTube would pick today).
                return@withContext
            }
            RestoredLibrarySources.remove(context, songId)
        }

        val song = database.song(songId).firstOrNull() ?: return@withContext
        val format = database.format(songId).firstOrNull()
        val (extension, mimeType) = audioFileType(format)
        val artistName = song.artists.joinToString(", ") { it.name }
        val title = song.song.title
        val fileNameBase = "[$songId] $artistName - $title"
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(200) // cap length to avoid filesystem limits
        val audioFileName = "$fileNameBase.$extension"

        // The restore flow copies this very file into the download cache, and completion calls
        // this function again: leave an identical copy where it is instead of deleting and
        // rewriting it. A stale copy (wrong name, wrong extension, wrong size) is replaced.
        if (!hasExportedAudio(audioFileName, mimeType, format)) {
            deleteDownloadFromMediaStore(songId)
            writeExportedAudio(songId, audioFileName, mimeType)
        }

        val lyricsEntity = database.lyrics(songId).firstOrNull()
        if (lyricsEntity != null && lyricsEntity.lyrics != LyricsEntity.LYRICS_NOT_FOUND) {
            deleteExportedLyrics(songId)
            writeExportedLyrics("$fileNameBase.lrc", lyricsEntity.lyrics)
        }
    }

    /** Container extension and MIME type for the format that was downloaded. */
    private fun audioFileType(format: FormatEntity?): Pair<String, String> = exportFileType(format?.mimeType)

    /** True when MediaStore already holds the exported audio with the expected name, type and size. */
    private fun hasExportedAudio(fileName: String, mimeType: String, format: FormatEntity?): Boolean {
        val expectedSize = format?.contentLength ?: 0L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                "${MediaStore.MediaColumns.MIME_TYPE} = ?"
            val selectionArgs = arrayOf(RELATIVE_PATH, fileName, mimeType)
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.SIZE),
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val size = cursor.getLong(0)
                    return size > 0 && (expectedSize <= 0L || size == expectedSize)
                }
            }
        } else {
            val file = File(exportDir(), fileName)
            return file.exists() && file.length() > 0 && (expectedSize <= 0L || file.length() == expectedSize)
        }
        return false
    }

    private fun exportDir() =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "InnerTune")

    private fun writeExportedAudio(songId: String, fileName: String, mimeType: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val audioUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } else {
            val dir = exportDir().apply { mkdirs() }
            File(dir, fileName).also { it.createNewFile() }.toUri()
        }
        if (audioUri == null) return

        try {
            resolver.openOutputStream(audioUri)?.use { output ->
                val dataSource = CacheDataSource.Factory()
                    .setCache(downloadCache)
                    .setUpstreamDataSourceFactory(null)
                    .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE or CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()

                val dataSpec = DataSpec.Builder()
                    .setKey(songId)
                    .setUri("innertune://download/$songId".toUri())
                    .build()
                try {
                    dataSource.open(dataSpec)
                    val buffer = ByteArray(65536)
                    var read: Int
                    while (dataSource.read(buffer, 0, buffer.size).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                } finally {
                    dataSource.close()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(
                    audioUri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
            // Delete the pending entry so it doesn't appear as a ghost file
            resolver.delete(audioUri, null, null)
        }
    }

    private fun writeExportedLyrics(fileName: String, lyrics: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
            }
        }
        try {
            val lyricsUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } else {
                val dir = exportDir().apply { mkdirs() }
                File(dir, fileName).also { it.createNewFile() }.toUri()
            }
            lyricsUri?.let { uri ->
                resolver.openOutputStream(uri)?.use { output ->
                    output.write(lyrics.toByteArray(Charsets.UTF_8))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun deleteExportedLyrics(songId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            context.contentResolver.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                selection,
                arrayOf(RELATIVE_PATH, "[$songId]%.lrc")
            )
        } else {
            exportDir().listFiles { _, name -> name.startsWith("[$songId]") && name.endsWith(".lrc") }
                ?.forEach { it.delete() }
        }
    }

    suspend fun deleteDownloadFromMediaStore(songId: String) = withContext(Dispatchers.IO) {
        RestoredLibrarySources.remove(context, songId)
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android stores RELATIVE_PATH as "Download/InnerTune/" — must be exact match
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            val selectionArgs = arrayOf(RELATIVE_PATH, "[$songId]%")
            resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, selectionArgs)
        } else {
            exportDir().listFiles { _, name -> name.startsWith("[$songId]") }?.forEach { it.delete() }
        }
    }

    internal companion object {
        /**
         * Container extension and MediaStore MIME type for a downloaded format's mimeType, so the
         * exported file is labelled as what it really is: Opus downloads are WebM/Ogg, not MP4.
         */
        internal fun exportFileType(mimeType: String?): Pair<String, String> {
            val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()
            return when (mime) {
                "audio/webm" -> "webm" to "audio/webm"
                "audio/ogg" -> "ogg" to "audio/ogg"
                else -> "m4a" to "audio/mp4"
            }
        }
    }
}
