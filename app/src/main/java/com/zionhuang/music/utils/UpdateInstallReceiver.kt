package com.zionhuang.music.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.zionhuang.music.R

/**
 * Receives the result of the PackageInstaller session started by [Updater.installUpdate].
 * STATUS_PENDING_USER_ACTION carries the system confirmation dialog Intent, which must be
 * started from an Activity context (we're a receiver, so add NEW_TASK).
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirmIntent)
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, R.string.update_installed, Toast.LENGTH_SHORT).show()
            }

            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val statusText = if (message.isBlank()) "status $status" else message
                Toast.makeText(
                    context,
                    context.getString(R.string.update_install_failed, statusText),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.zionhuang.music.action.UPDATE_INSTALL_STATUS"
    }
}
