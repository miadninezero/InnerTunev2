package com.zionhuang.music.playback

import android.content.Context
import android.net.ConnectivityManager
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.media3.common.PlaybackException
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import com.zionhuang.innertube.YouTube
import com.zionhuang.music.R
import com.zionhuang.music.constants.AudioQuality
import com.zionhuang.music.constants.AudioQualityKey
import com.zionhuang.music.db.MusicDatabase
import com.zionhuang.music.db.entities.FormatEntity
import com.zionhuang.music.di.DownloadCache
import com.zionhuang.music.di.PlayerCache
import com.zionhuang.music.utils.enumPreference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton

import com.zionhuang.music.playback.LocalSyncUtil
import kotlinx.coroutines.CoroutineScope

@Singleton
class DownloadUtil @Inject constructor(
    @ApplicationContext context: Context,
    val database: MusicDatabase,
    val databaseProvider: DatabaseProvider,
    @DownloadCache val downloadCache: SimpleCache,
    @PlayerCache val playerCache: SimpleCache,
    private val localSyncUtil: LocalSyncUtil
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val connectivityManager = context.getSystemService<ConnectivityManager>()!!
    private val audioQuality by enumPreference(context, AudioQualityKey, AudioQuality.AUTO)
    private val songUrlCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    private val dataSourceFactory = ResolvingDataSource.Factory(
        CacheDataSource.Factory()
            .setCache(playerCache)
            .setUpstreamDataSourceFactory(
                androidx.media3.datasource.DefaultDataSource.Factory(
                    context,
                    OkHttpDataSource.Factory(
                        OkHttpClient.Builder()
                            .proxy(YouTube.proxy)
                            .build()
                    )
                )
            )
    ) { dataSpec ->
        val mediaId = dataSpec.key ?: error("No media id")

        // Same caveat as playback: only keep the bare media id URI when the whole requested
        // range is cached; a partial cache hit must still resolve a real stream URL.
        if (playerCache.coversRequest(mediaId, dataSpec.position, dataSpec.length)) {
            return@Factory dataSpec
        }

        // Restored songs keep the SAF document they were scanned from. MediaStore.Downloads
        // rows are owned by the install that created them, so querying MediaStore after a
        // reinstall finds nothing even though the file is still there.
        RestoredLibrarySources.get(context, mediaId)?.let { uri ->
            if (RestoredLibrarySources.isReadable(context, uri)) {
                return@Factory dataSpec.withUri(uri)
            }
            RestoredLibrarySources.remove(context, mediaId)
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
            // Audio rows only: the lyrics .lrc shares the "[id] " prefix and must never be
            // picked as the track to download.
            val selection = "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND " +
                "${android.provider.MediaStore.MediaColumns.MIME_TYPE} LIKE ?"
            val selectionArgs = arrayOf("%InnerTune%", "[$mediaId]%", "audio/%")
            resolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, selectionArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    val uri = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                    return@Factory dataSpec.withUri(uri)
                }
            }
        } else {
             val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "InnerTune")
             val files = dir.listFiles { _, name ->
                 name.startsWith("[$mediaId]") && (name.endsWith(".m4a") || name.endsWith(".webm") || name.endsWith(".ogg"))
             }
             if (files?.isNotEmpty() == true) {
                 return@Factory dataSpec.withUri(files[0].toUri())
             }
        }

        songUrlCache[mediaId]?.takeIf { it.second > System.currentTimeMillis() }?.let {
            return@Factory dataSpec.withUri(it.first.toUri())
        }

        val playedFormat = runBlocking(Dispatchers.IO) { database.format(mediaId).first() }
        val playerResponse = runBlocking(Dispatchers.IO) {
            YouTube.player(mediaId)
        }.getOrThrow()
        if (playerResponse.playabilityStatus.status != "OK") {
            val reason = playerResponse.playabilityStatus.reason
            val userMessage = com.zionhuang.music.utils.PlayabilityUtil.userMessageForReason(context, reason)
            com.zionhuang.music.utils.LogBuffer.appendToLiveFile(context, "DownloadUtil", "W", "playabilityStatus not OK for $mediaId: reason=$reason")
            throw PlaybackException(userMessage, null, PlaybackException.ERROR_CODE_REMOTE_ERROR)
        }

        // Only direct, unciphered audio URLs can be downloaded. Prefer the format the song was
        // last played with, then the quality preference; a stored itag the current response
        // no longer offers (clients differ in their format lists) falls back instead of failing.
        val audioFormats = playerResponse.streamingData?.adaptiveFormats.orEmpty()
            .filter { it.isAudio && !it.url.isNullOrBlank() }
        if (audioFormats.isEmpty()) {
            throw PlaybackException(context.getString(R.string.error_no_stream), null, PlaybackException.ERROR_CODE_REMOTE_ERROR)
        }
        val format = (playedFormat?.let { played -> audioFormats.find { it.itag == played.itag } }
            ?: audioFormats.maxByOrNull {
                it.bitrate * when (audioQuality) {
                    AudioQuality.AUTO -> if (connectivityManager.isActiveNetworkMetered) -1 else 1
                    AudioQuality.HIGH -> 1
                    AudioQuality.LOW -> -1
                } + (if (it.mimeType.startsWith("audio/webm")) 10240 else 0) // prefer opus stream
            }
            ?: audioFormats.first()
            ).let {
            // Specify range to avoid YouTube's throttling
            val contentLength = it.contentLength
            it.copy(url = if (contentLength != null && contentLength > 0) "${it.url}&range=0-$contentLength" else it.url)
        }
        val formatUrl = format.url!!

        database.query {
            upsert(
                FormatEntity(
                    id = mediaId,
                    itag = format.itag,
                    mimeType = format.mimeType.split(";")[0],
                    codecs = format.mimeType.split("codecs=").getOrNull(1)?.removeSurrounding("\"") ?: "opus",
                    bitrate = format.bitrate,
                    sampleRate = format.audioSampleRate,
                    contentLength = format.contentLength ?: 0L,
                    loudnessDb = playerResponse.playerConfig?.audioConfig?.loudnessDb
                )
            )
        }

        val expiresInSeconds: Long = playerResponse.streamingData?.expiresInSeconds?.toLong() ?: 21600L
        val safeExpiresAt: Long = System.currentTimeMillis() + (expiresInSeconds * 1000L) - 60_000L
        songUrlCache[mediaId] = formatUrl to safeExpiresAt
        dataSpec.withUri(formatUrl.toUri())
    }
    val downloadNotificationHelper = DownloadNotificationHelper(context, ExoDownloadService.CHANNEL_ID)
    val downloadManager: DownloadManager = DownloadManager(context, databaseProvider, downloadCache, dataSourceFactory, Executor(Runnable::run)).apply {
        maxParallelDownloads = 3
        addListener(
            ExoDownloadService.TerminalStateNotificationHelper(
                context = context,
                notificationHelper = downloadNotificationHelper,
                nextNotificationId = ExoDownloadService.NOTIFICATION_ID + 1
            )
        )
    }
    val downloads = MutableStateFlow<Map<String, Download>>(emptyMap())

    fun getDownload(songId: String?): Flow<Download?> = downloads.map { it[songId] }

    init {
        val result = mutableMapOf<String, Download>()
        val cursor = downloadManager.downloadIndex.getDownloads()
        while (cursor.moveToNext()) {
            result[cursor.download.request.id] = cursor.download
        }
        downloads.value = result
        downloadManager.addListener(
            object : DownloadManager.Listener {
                override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                    downloads.update { map ->
                        map.toMutableMap().apply {
                            set(download.request.id, download)
                        }
                    }
                    if (download.state == Download.STATE_COMPLETED) {
                        scope.launch {
                            localSyncUtil.exportDownloadToMediaStore(download.request.id)
                        }
                    }
                }

                override fun onDownloadRemoved(downloadManager: androidx.media3.exoplayer.offline.DownloadManager, download: Download) {
                    downloads.update { map ->
                        map.toMutableMap().apply {
                            remove(download.request.id)
                        }
                    }
                    scope.launch {
                        localSyncUtil.deleteDownloadFromMediaStore(download.request.id)
                    }
                }
            }
        )
    }
}