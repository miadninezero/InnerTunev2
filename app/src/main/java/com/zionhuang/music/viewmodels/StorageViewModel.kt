package com.zionhuang.music.viewmodels

import androidx.lifecycle.ViewModel
import com.zionhuang.music.playback.LocalSyncUtil
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class StorageViewModel @Inject constructor(
    private val localSyncUtil: LocalSyncUtil
) : ViewModel() {
    /** Removes duplicate copies of downloaded songs/lyrics from `Download/InnerTune`. */
    suspend fun cleanUpDuplicateExports(): LocalSyncUtil.ExportCleanupResult =
        localSyncUtil.cleanUpDuplicateExports()
}
