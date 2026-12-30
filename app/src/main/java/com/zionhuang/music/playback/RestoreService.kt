package com.zionhuang.music.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.zionhuang.music.MainActivity
import com.zionhuang.music.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Runs a folder restore as a foreground service so it is not cancelled when the user leaves the
 * Backup & restore screen (the old implementation used `viewModelScope`, which produced
 * "Scan failed: Job was cancelled" whenever the screen closed or the activity was recreated).
 */
@AndroidEntryPoint
class RestoreService : Service() {
    @Inject
    lateinit var libraryScanner: LibraryScanner

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanJob: Job? = null
    private var lastNotifiedProgress = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val folderUri = intent?.data
        if (folderUri == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (scanJob?.isActive == true) {
            return START_NOT_STICKY
        }

        createNotificationChannel()
        lastNotifiedProgress = -1
        val initialNotification = buildProgressNotification(0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        scanJob = scope.launch {
            try {
                val count = libraryScanner.scanFolder(folderUri) { processed, total ->
                    notifyProgress(processed, total)
                }
                val message = if (count > 0) {
                    getString(R.string.restored_songs_from_folder, count)
                } else {
                    getString(R.string.no_songs_found_in_folder)
                }
                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.scan_failed, e.message.orEmpty()),
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notifyProgress(processed: Int, total: Int) {
        // One notification per song would be spammy; keep it to every few songs and at the end.
        if (total <= 0) return
        if (processed != 0 && processed != total && processed - lastNotifiedProgress < 5) return
        lastNotifiedProgress = processed
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildProgressNotification(processed, total))
        }
    }

    private fun buildProgressNotification(processed: Int, total: Int) = NotificationCompat.Builder(
        this,
        CHANNEL_ID
    )
        .setSmallIcon(R.drawable.sync)
        .setContentTitle(getString(R.string.restore_notification_title))
        .setContentText(
            if (total <= 0) getString(R.string.restore_notification_scanning)
            else getString(R.string.restore_notification_progress, processed, total)
        )
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .apply {
            if (total > 0) {
                setProgress(total, processed, false)
            } else {
                setProgress(0, 0, true)
            }
        }
        .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.restore_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.restore_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "library_restore"
        const val NOTIFICATION_ID = 889

        fun start(context: Context, folderUri: Uri) {
            val intent = Intent(context, RestoreService::class.java).setData(folderUri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
