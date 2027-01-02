package com.zionhuang.music.playback

import androidx.media3.common.C
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache

/**
 * Returns whether [this] cache holds the complete range requested by a data spec
 * ([position], [length]). A [length] of [C.LENGTH_UNSET] means the request is open-ended
 * (progressive stream of unknown size), in which case the cached content length recorded in
 * the cache metadata is used to determine whether the rest of the resource is cached.
 *
 * A plain `isCached(key, position, 1)` check is not enough: it is true as soon as any
 * cached bytes start at [position] (partially played/preloaded track, interrupted download,
 * partly evicted span). When the resolver takes that shortcut it leaves the bare media id
 * as the URI; after the cached prefix is consumed, CacheDataSource switches to its upstream
 * and the bare id is then treated as a local file path, failing with
 * ERROR_CODE_IO_FILE_NOT_FOUND (2005) instead of continuing to stream.
 */
internal fun SimpleCache.coversRequest(key: String, position: Long, length: Long): Boolean {
    if (length != C.LENGTH_UNSET.toLong()) {
        return length > 0 && isCached(key, position, length)
    }
    val contentLength = ContentMetadata.getContentLength(getContentMetadata(key))
    if (contentLength == C.LENGTH_UNSET.toLong() || contentLength < position) return false
    val remaining = contentLength - position
    return remaining > 0 && isCached(key, position, remaining)
}
