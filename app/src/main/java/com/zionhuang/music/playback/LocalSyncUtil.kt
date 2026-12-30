package com.zionhuang.music.playback

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import com.zionhuang.music.db.MusicDatabase
import com.zionhuang.music.db.entities.FormatEntity
import com.zionhuang.music.db.entities.LyricsEntity
import com.zionhuang.music.di.DownloadCache
import com.zionhuang.music.utils.LogBuffer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val exportMutex = Mutex()

    suspend fun exportDownloadToMediaStore(songId: String) = exportMutex.withLock {
        withContext(Dispatchers.IO) {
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
            deleteExportedAudioRows(songId)
            val leftover = findExportedAudioUri(songId)
            if (leftover != null) {
                // MediaStore refused to delete a file exported by a previous install. Reuse that
                // file rather than letting insert() auto-rename a duplicate "(1)" copy.
                RestoredLibrarySources.put(context, songId, leftover)
            } else {
                writeExportedAudio(songId, audioFileName, mimeType)
            }
        }

        val lyricsEntity = database.lyrics(songId).firstOrNull()
        if (lyricsEntity != null && lyricsEntity.lyrics != LyricsEntity.LYRICS_NOT_FOUND) {
            deleteExportedLyrics(songId)
            writeExportedLyrics("$fileNameBase.lrc", lyricsEntity.lyrics)
        }
        }
    }

    /** Container extension and MIME type for the format that was downloaded. */
    private fun audioFileType(format: FormatEntity?): Pair<String, String> = exportFileType(format?.mimeType)

    /** True when MediaStore already holds the exported audio with the expected name, type and size. */
    private fun hasExportedAudio(fileName: String, mimeType: String, format: FormatEntity?): Boolean {
        val expectedSize = format?.contentLength ?: 0L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                "${MediaStore.MediaColumns.MIME_TYPE} = ?"
            val selectionArgs = arrayOf("$RELATIVE_PATH%", fileName, mimeType)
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

    /** True when MediaStore inserted [uri] under a collision name (`Name (1).ext`). */
    private fun isMediaStoreRenamed(
        resolver: android.content.ContentResolver,
        uri: android.net.Uri,
        requestedName: String
    ): Boolean {
        val actualName = runCatching {
            resolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return isAutoRenamedName(requestedName, actualName)
    }

    /** All exported audio rows for a song, including leftovers with a different extension/suffix. */
    private fun findExportedAudioUris(songId: String): List<android.net.Uri> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val uris = mutableListOf<android.net.Uri>()
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} NOT LIKE ?"
        val selectionArgs = arrayOf("$RELATIVE_PATH%", "[$songId]%", "%.lrc")
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            while (cursor.moveToNext()) {
                uris += android.content.ContentUris.withAppendedId(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idColumn)
                )
            }
        }
        return uris
    }

    private fun findExportedAudioUri(songId: String): android.net.Uri? =
        findExportedAudioUris(songId).firstOrNull()

    /** Deletes every old exported audio copy for this id (name/ext/path variations included). */
    private fun deleteExportedAudioRows(songId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            findExportedAudioUris(songId).forEach { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        } else {
            exportDir().listFiles { _, name ->
                name.startsWith("[$songId]") && !name.endsWith(".lrc", ignoreCase = true)
            }?.forEach { it.delete() }
        }
    }

    /**
     * Belt-and-braces cleanup for files written by a previous install: MediaStore.delete can only
     * remove rows owned by this install, but the persisted SAF tree lets us delete the document.
     */
    private fun deleteExportedAudioViaSaf(songId: String, includeLyrics: Boolean = false) {
        val folderUri = RestoredLibrarySources.getFolder(context) ?: return
        val root = DocumentFile.fromTreeUri(context, folderUri) ?: return
        fun walk(dir: DocumentFile, depth: Int) {
            if (depth > 3) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children) {
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else {
                    val name = child.name ?: continue
                    if (name.startsWith("[$songId]") &&
                        (includeLyrics || !name.endsWith(".lrc", ignoreCase = true))
                    ) {
                        runCatching { child.delete() }
                    }
                }
            }
        }
        walk(root, 0)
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

        // MediaStore silently renames a new file when one with the same name already exists
        // ("Title (1).webm"). That happens after a reinstall or a .backup restore, where the
        // previous install's file is still in Download/InnerTune but its MediaStore row is not
        // visible to us. Drop the fresh copy instead of leaving a duplicate behind.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            isMediaStoreRenamed(resolver, audioUri, fileName)
        ) {
            runCatching { resolver.delete(audioUri, null, null) }
            LogBuffer.appendToLiveFile(
                context,
                "LocalSyncUtil",
                "I",
                "Skipped duplicate export for $songId: $fileName already exists"
            )
            return
        }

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
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            context.contentResolver.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                selection,
                arrayOf("$RELATIVE_PATH%", "[$songId]%.lrc")
            )
        } else {
            exportDir().listFiles { _, name -> name.startsWith("[$songId]") && name.endsWith(".lrc") }
                ?.forEach { it.delete() }
        }
    }

    suspend fun deleteDownloadFromMediaStore(songId: String) = exportMutex.withLock {
        withContext(Dispatchers.IO) {
            deleteDownloadFromMediaStoreLocked(songId)
        }
    }

    private fun deleteDownloadFromMediaStoreLocked(songId: String) {
        RestoredLibrarySources.remove(context, songId)
        deleteExportedAudioRows(songId)
        deleteExportedAudioViaSaf(songId, includeLyrics = true)
        deleteExportedLyrics(songId)
    }

    data class ExportCleanupResult(val removedFiles: Int, val freedBytes: Long)

    /**
     * Removes duplicate copies of exported songs/lyrics in `Download/InnerTune` (left behind by
     * earlier builds or MediaStore's automatic "(1)" renaming) and keeps one file per song.
     * Looks at both MediaStore rows and the persisted SAF folder so files written by a previous
     * install can be cleaned up too.
     */
    suspend fun cleanUpDuplicateExports(): ExportCleanupResult = exportMutex.withLock {
        withContext(Dispatchers.IO) { cleanUpDuplicateExportsLocked() }
    }

    private fun cleanUpDuplicateExportsLocked(): ExportCleanupResult {
        val entries = LinkedHashMap<String, ExportEntry>()
        fun add(entry: ExportEntry) {
            val existing = entries[entry.name]
            entries[entry.name] = ExportEntry(
                name = entry.name,
                size = maxOf(entry.size, existing?.size ?: 0L),
                uri = entry.uri ?: existing?.uri,
                document = entry.document ?: existing?.document,
                file = entry.file ?: existing?.file
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            runCatching {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(
                        MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.SIZE
                    ),
                    selection,
                    arrayOf("$RELATIVE_PATH%", "[%"),
                    null
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameColumn) ?: continue
                        if (!EXPORT_NAME_PATTERN.containsMatchIn(name)) continue
                        add(
                            ExportEntry(
                                name = name,
                                size = cursor.getLong(sizeColumn),
                                uri = android.content.ContentUris.withAppendedId(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    cursor.getLong(idColumn)
                                )
                            )
                        )
                    }
                }
            }
        } else {
            exportDir().listFiles()?.forEach { file ->
                if (EXPORT_NAME_PATTERN.containsMatchIn(file.name)) {
                    add(ExportEntry(file.name, file.length(), file = file))
                }
            }
        }

        val folderUri = RestoredLibrarySources.getFolder(context)
        val root = folderUri?.let { DocumentFile.fromTreeUri(context, it) }
        if (root != null) {
            fun walk(dir: DocumentFile, depth: Int) {
                if (depth > 3) return
                val children = runCatching { dir.listFiles() }.getOrNull() ?: return
                for (child in children) {
                    if (child.isDirectory) {
                        walk(child, depth + 1)
                    } else {
                        val name = child.name ?: continue
                        if (EXPORT_NAME_PATTERN.containsMatchIn(name)) {
                            add(ExportEntry(name, child.length(), document = child))
                        }
                    }
                }
            }
            walk(root, 0)
        }

        val plan = planDuplicateDeletion(entries.values.map { ExportedName(it.name, it.size) })
        if (plan.isEmpty()) return ExportCleanupResult(0, 0L)

        var removed = 0
        var freed = 0L
        for (name in plan) {
            val entry = entries[name] ?: continue
            var deleted = false
            entry.document?.let { document ->
                if (runCatching { document.delete() }.getOrDefault(false)) deleted = true
            }
            entry.uri?.let { uri ->
                if (runCatching { context.contentResolver.delete(uri, null, null) }.getOrDefault(0) > 0) {
                    deleted = true
                }
            }
            entry.file?.let { file ->
                if (runCatching { file.delete() }.getOrDefault(false)) deleted = true
            }
            if (deleted) {
                removed++
                freed += entry.size
            }
        }

        // If a restored song pointed at a duplicate we removed, move it to the surviving file.
        val keptBySong = mutableMapOf<String, android.net.Uri>()
        val deletedUrisBySong = mutableMapOf<String, MutableSet<String>>()
        entries.values.forEach { entry ->
            if (entry.name.endsWith(".lrc", ignoreCase = true)) return@forEach
            val songId = EXPORT_NAME_PATTERN.find(entry.name)?.groupValues?.get(1) ?: return@forEach
            if (entry.name in plan) {
                val set = deletedUrisBySong.getOrPut(songId) { mutableSetOf() }
                entry.document?.uri?.toString()?.let { set.add(it) }
                entry.uri?.toString()?.let { set.add(it) }
            } else {
                val keepUri = entry.document?.uri ?: entry.uri
                if (keepUri != null) keptBySong[songId] = keepUri
            }
        }
        deletedUrisBySong.forEach { (songId, deleted) ->
            val stored = RestoredLibrarySources.get(context, songId) ?: return@forEach
            if (stored.toString() !in deleted) return@forEach
            val keeper = keptBySong[songId]
            if (keeper != null && RestoredLibrarySources.isReadable(context, keeper)) {
                RestoredLibrarySources.put(context, songId, keeper)
            } else {
                RestoredLibrarySources.remove(context, songId)
            }
        }

        return ExportCleanupResult(removed, freed)
    }

    private data class ExportEntry(
        val name: String,
        val size: Long,
        val uri: android.net.Uri? = null,
        val document: DocumentFile? = null,
        val file: File? = null
    )

    internal data class ExportedName(val name: String, val size: Long)

    internal companion object {
        private val EXPORT_NAME_PATTERN = Regex("^\\[([A-Za-z0-9_-]{11})\\]")
        private val DUPLICATE_SUFFIX_PATTERN = Regex(" \\(\\d+\\)(\\.[A-Za-z0-9]+)?$")

        /** True when `actual` is MediaStore's collision name `requested (N).ext`. */
        internal fun isAutoRenamedName(requested: String, actual: String?): Boolean {
            if (actual == null || actual == requested) return false
            val dot = requested.lastIndexOf('.')
            val base = if (dot > 0) requested.substring(0, dot) else requested
            val ext = if (dot > 0) requested.substring(dot) else ""
            return Regex("^${Regex.escape(base)} \\(\\d+\\)${Regex.escape(ext)}$").matches(actual)
        }

        /**
         * Names that should be deleted to leave one copy per song (and per lyrics file). The
         * original name without a " (1)" suffix wins; otherwise the largest file.
         */
        internal fun planDuplicateDeletion(files: List<ExportedName>): Set<String> {
            val toDelete = mutableSetOf<String>()
            files.groupBy { file ->
                val id = EXPORT_NAME_PATTERN.find(file.name)?.groupValues?.get(1)
                val kind = if (file.name.endsWith(".lrc", ignoreCase = true)) "lrc" else "audio"
                if (id != null) "$id|$kind" else "raw|${file.name}"
            }.values.forEach { group ->
                if (group.size <= 1) return@forEach
                val keeper = group.sortedWith(
                    compareBy<ExportedName> { DUPLICATE_SUFFIX_PATTERN.containsMatchIn(it.name) }
                        .thenByDescending { it.size }
                        .thenBy { it.name }
                ).first()
                group.filter { it.name != keeper.name }.forEach { toDelete += it.name }
            }
            return toDelete
        }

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
