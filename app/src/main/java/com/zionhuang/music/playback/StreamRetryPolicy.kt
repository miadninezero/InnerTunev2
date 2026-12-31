package com.zionhuang.music.playback

import androidx.media3.common.PlaybackException

/**
 * Decides whether a playback error should be retried by resolving a fresh stream URL.
 *
 * A track can fail partway with an HTTP 403 when YouTube stops accepting the URL that was
 * handed out earlier (the "Source error (2004)" case). Re-preparing the item makes
 * MusicService's ResolvingDataSource ask YouTube.player() again, so those errors get up to
 * [maxAttempts] automatic retries. Errors that another URL cannot fix (unsupported container
 * or decoder) are left to the user or to auto-skip.
 *
 * The counter resets when the track changes, when [reset] is called (manual retry), or when
 * the previous failure is older than [resetAfterMs] — so a song that failed once, was
 * recovered, and failed again much later still gets its retries back.
 */
class StreamRetryPolicy(
    private val maxAttempts: Int = 2,
    private val resetAfterMs: Long = 45_000L,
) {
    private var lastMediaId: String? = null
    private var lastFailureAt = 0L

    /** Number of automatic attempts already scheduled for the current failure streak. */
    var attempts = 0
        private set

    fun shouldRetry(mediaId: String?, errorCode: Int, nowMs: Long, networkAvailable: Boolean): Boolean {
        if (mediaId == null || !networkAvailable || !isRecoverable(errorCode)) return false
        if (mediaId != lastMediaId || nowMs - lastFailureAt > resetAfterMs) {
            lastMediaId = mediaId
            attempts = 0
        }
        lastFailureAt = nowMs
        if (attempts >= maxAttempts) return false
        attempts++
        return true
    }

    fun reset() {
        lastMediaId = null
        attempts = 0
        lastFailureAt = 0L
    }

    companion object {
        fun isRecoverable(errorCode: Int): Boolean =
            errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                errorCode == PlaybackException.ERROR_CODE_REMOTE_ERROR ||
                errorCode == PlaybackException.ERROR_CODE_TIMEOUT ||
                errorCode == MusicService.ERROR_CODE_NO_STREAM
    }
}
