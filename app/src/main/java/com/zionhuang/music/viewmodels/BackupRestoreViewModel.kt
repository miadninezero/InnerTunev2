package com.zionhuang.music.viewmodels

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zionhuang.music.MainActivity
import com.zionhuang.music.R
import com.zionhuang.music.db.InternalDatabase
import com.zionhuang.music.db.MusicDatabase
import com.zionhuang.music.extensions.div
import com.zionhuang.music.extensions.tryOrNull
import com.zionhuang.music.extensions.zipInputStream
import com.zionhuang.music.extensions.zipOutputStream
import com.zionhuang.music.playback.LibraryScanner
import com.zionhuang.music.playback.MusicService
import com.zionhuang.music.playback.MusicService.Companion.PERSISTENT_QUEUE_FILE
import com.zionhuang.music.utils.reportException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import javax.inject.Inject
import kotlin.system.exitProcess

@HiltViewModel
class BackupRestoreViewModel @Inject constructor(
    val database: MusicDatabase,
    private val libraryScanner: LibraryScanner,
) : ViewModel() {
    fun backup(context: Context, uri: Uri) {
        runCatching {
            context.applicationContext.contentResolver.openOutputStream(uri)?.use {
                it.buffered().zipOutputStream().use { outputStream ->
                    (context.filesDir / "datastore" / SETTINGS_FILENAME).inputStream().buffered().use { inputStream ->
                        outputStream.putNextEntry(ZipEntry(SETTINGS_FILENAME))
                        inputStream.copyTo(outputStream)
                    }
                    runBlocking(Dispatchers.IO) {
                        database.checkpoint()
                    }
                    FileInputStream(database.openHelper.writableDatabase.path).use { inputStream ->
                        outputStream.putNextEntry(ZipEntry(InternalDatabase.DB_NAME))
                        inputStream.copyTo(outputStream)
                    }
                }
            }
        }.onSuccess {
            Toast.makeText(context, R.string.backup_create_success, Toast.LENGTH_SHORT).show()
        }.onFailure {
            reportException(it)
            Toast.makeText(context, R.string.backup_create_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun restore(context: Context, uri: Uri) {
        runCatching {
            context.applicationContext.contentResolver.openInputStream(uri)?.use {
                it.zipInputStream().use { inputStream ->
                    var entry = tryOrNull { inputStream.nextEntry } // prevent ZipException
                    while (entry != null) {
                        when (entry.name) {
                            SETTINGS_FILENAME -> {
                                (context.filesDir / "datastore" / SETTINGS_FILENAME).outputStream().use { outputStream ->
                                    inputStream.copyTo(outputStream)
                                }
                            }

                            InternalDatabase.DB_NAME -> {
                                runBlocking(Dispatchers.IO) {
                                    database.checkpoint()
                                }
                                val databaseFile = File(
                                    database.openHelper.writableDatabase.path
                                        ?: context.getDatabasePath(InternalDatabase.DB_NAME).path
                                )
                                database.close()
                                deleteDatabaseSidecars(databaseFile)
                                FileOutputStream(databaseFile).use { outputStream ->
                                    inputStream.copyTo(outputStream)
                                }
                                deleteDatabaseSidecars(databaseFile)
                            }
                        }
                        entry = tryOrNull { inputStream.nextEntry } // prevent ZipException
                    }
                }
            }
            context.stopService(Intent(context, MusicService::class.java))
            context.filesDir.resolve(PERSISTENT_QUEUE_FILE).delete()
            context.startActivity(Intent(context, MainActivity::class.java))
            exitProcess(0)
        }.onFailure {
            reportException(it)
            Toast.makeText(context, R.string.restore_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun scanFolder(context: Context, folderUri: android.net.Uri) {
        viewModelScope.launch {
            try {
                Toast.makeText(context, context.getString(R.string.scanning_folder), Toast.LENGTH_SHORT).show()
                val count = libraryScanner.scanFolder(folderUri)
                if (count > 0) {
                    Toast.makeText(context, context.getString(R.string.restored_songs_from_folder, count), Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, context.getString(R.string.no_songs_found_in_folder), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(context, context.getString(R.string.scan_failed, e.message.orEmpty()), Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * A leftover `-wal`/`-shm` pair from the previous library would be replayed into the
     * restored `song.db` (or discarded), which can hide part of the restored library.
     */
    private fun deleteDatabaseSidecars(databaseFile: File) {
        runCatching { File("${databaseFile.path}-wal").delete() }
        runCatching { File("${databaseFile.path}-shm").delete() }
    }

    companion object {
        const val SETTINGS_FILENAME = "settings.preferences_pb"
    }
}
