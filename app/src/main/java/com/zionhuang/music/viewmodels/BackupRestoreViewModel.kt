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
import com.zionhuang.music.playback.RestoreService
import com.zionhuang.music.playback.MusicService
import com.zionhuang.music.playback.MusicService.Companion.PERSISTENT_QUEUE_FILE
import com.zionhuang.music.utils.reportException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import javax.inject.Inject
import kotlin.system.exitProcess

@HiltViewModel
class BackupRestoreViewModel @Inject constructor(
    val database: MusicDatabase,
) : ViewModel() {
    fun backup(context: Context, uri: Uri) {
        // Copying the database and settings can take seconds on a large library; keep it off
        // the main thread so the SAF picker callback never blocks the UI.
        val appContext = context.applicationContext
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.buffered().zipOutputStream().use { outputStream ->
                            (appContext.filesDir / "datastore" / SETTINGS_FILENAME).inputStream().buffered().use { inputStream ->
                                outputStream.putNextEntry(ZipEntry(SETTINGS_FILENAME))
                                inputStream.copyTo(outputStream)
                                outputStream.closeEntry()
                            }
                            database.checkpoint()
                            FileInputStream(database.openHelper.writableDatabase.path).use { inputStream ->
                                outputStream.putNextEntry(ZipEntry(InternalDatabase.DB_NAME))
                                inputStream.copyTo(outputStream)
                                outputStream.closeEntry()
                            }
                        }
                    } ?: error("Could not open the backup destination")
                }
            }
            result.onSuccess {
                Toast.makeText(appContext, R.string.backup_create_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                reportException(it)
                Toast.makeText(appContext, R.string.backup_create_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun restore(context: Context, uri: Uri) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { restoreFromZip(appContext, uri) }
            }
            result.onSuccess {
                appContext.stopService(Intent(appContext, MusicService::class.java))
                appContext.filesDir.resolve(PERSISTENT_QUEUE_FILE).delete()
                appContext.startActivity(
                    Intent(appContext, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                exitProcess(0)
            }.onFailure {
                reportException(it)
                Toast.makeText(appContext, R.string.restore_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun restoreFromZip(context: Context, uri: Uri) {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.zipInputStream().use { inputStream ->
                var entry = tryOrNull { inputStream.nextEntry } // prevent ZipException
                while (entry != null) {
                    when (entry.name) {
                        SETTINGS_FILENAME -> {
                            (context.filesDir / "datastore" / SETTINGS_FILENAME).outputStream().use { outputStream ->
                                inputStream.copyTo(outputStream)
                            }
                        }

                        InternalDatabase.DB_NAME -> {
                            database.checkpoint()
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
        } ?: error("Could not open the backup file")
    }

    fun scanFolder(context: Context, folderUri: android.net.Uri) {
        // Forward to a foreground service: a coroutine in viewModelScope is cancelled as soon
        // as the user leaves this screen, which surfaced as "Scan failed: Job was cancelled".
        RestoreService.start(context.applicationContext, folderUri)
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
