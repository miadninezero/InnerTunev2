package com.zionhuang.music.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRetryPolicyTest {
    private val forbidden = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

    @Test
    fun retriesStreamRefusalsTwiceThenStops() {
        val policy = StreamRetryPolicy()
        assertTrue(policy.shouldRetry("song", forbidden, nowMs = 0, networkAvailable = true))
        assertTrue(policy.shouldRetry("song", forbidden, nowMs = 1_000, networkAvailable = true))
        assertFalse(policy.shouldRetry("song", forbidden, nowMs = 2_000, networkAvailable = true))
    }

    @Test
    fun resetsForAnotherTrackOrAfterTheWindow() {
        val policy = StreamRetryPolicy(resetAfterMs = 45_000)
        assertTrue(policy.shouldRetry("song-a", forbidden, nowMs = 0, networkAvailable = true))
        assertTrue(policy.shouldRetry("song-a", forbidden, nowMs = 1_000, networkAvailable = true))
        assertFalse(policy.shouldRetry("song-a", forbidden, nowMs = 2_000, networkAvailable = true))

        assertTrue(policy.shouldRetry("song-b", forbidden, nowMs = 3_000, networkAvailable = true))
        assertTrue(policy.shouldRetry("song-b", forbidden, nowMs = 4_000, networkAvailable = true))
        assertFalse(policy.shouldRetry("song-b", forbidden, nowMs = 5_000, networkAvailable = true))

        // The same track again after a long, healthy stretch of playback gets fresh attempts.
        assertTrue(policy.shouldRetry("song-b", forbidden, nowMs = 60_000, networkAvailable = true))
    }

    @Test
    fun manualRetryResetsTheCounter() {
        val policy = StreamRetryPolicy()
        assertTrue(policy.shouldRetry("song", forbidden, nowMs = 0, networkAvailable = true))
        assertTrue(policy.shouldRetry("song", forbidden, nowMs = 1_000, networkAvailable = true))
        assertFalse(policy.shouldRetry("song", forbidden, nowMs = 2_000, networkAvailable = true))

        policy.reset()
        assertTrue(policy.shouldRetry("song", forbidden, nowMs = 3_000, networkAvailable = true))
    }

    @Test
    fun skipsRetryWhenOfflineOrUnrecoverable() {
        val policy = StreamRetryPolicy()
        assertFalse(policy.shouldRetry("song", forbidden, nowMs = 0, networkAvailable = false))
        assertFalse(policy.shouldRetry(null, forbidden, nowMs = 0, networkAvailable = true))
        assertFalse(
            policy.shouldRetry(
                "song",
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                nowMs = 0,
                networkAvailable = true,
            )
        )
        assertTrue(StreamRetryPolicy.isRecoverable(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertTrue(StreamRetryPolicy.isRecoverable(MusicService.ERROR_CODE_NO_STREAM))
        assertFalse(StreamRetryPolicy.isRecoverable(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
    }
}
