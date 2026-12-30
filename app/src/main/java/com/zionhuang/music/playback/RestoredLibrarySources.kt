package com.zionhuang.music.playback

import android.content.Context
import android.net.Uri

/**
 * Maps a song restored by [LibraryScanner] to the SAF document it was read from.
 *
 * Files written to `Download/InnerTune` by a previous install are still readable through the
 * folder permission the user granted, but their MediaStore.Downloads rows are not visible to the
 * new install. Keeping the document URI lets [DownloadUtil] and MusicService use the user's
 * existing file directly instead of falling back to the network.
 */
object RestoredLibrarySources {
    private const val PREFS_NAME = "restored_library_sources"
    private const val FOLDER_KEY = "\u0000restore_folder"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun put(context: Context, songId: String, uri: Uri) {
        prefs(context).edit().putString(songId, uri.toString()).apply()
    }

    /** The folder tree the user picked for restore, so old files can also be cleaned up. */
    fun putFolder(context: Context, uri: Uri) {
        prefs(context).edit().putString(FOLDER_KEY, uri.toString()).apply()
    }

    fun getFolder(context: Context): Uri? {
        val value = prefs(context).getString(FOLDER_KEY, null) ?: return null
        return runCatching { Uri.parse(value) }.getOrNull()
    }

    fun get(context: Context, songId: String): Uri? {
        val value = prefs(context).getString(songId, null) ?: return null
        return runCatching { Uri.parse(value) }.getOrNull()
    }

    fun remove(context: Context, songId: String) {
        prefs(context).edit().remove(songId).apply()
    }

    /** True when the persisted SAF permission still lets us open the document. */
    fun isReadable(context: Context, uri: Uri): Boolean = runCatching {
        val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r")
        descriptor?.close()
        descriptor != null
    }.getOrDefault(false)
}
