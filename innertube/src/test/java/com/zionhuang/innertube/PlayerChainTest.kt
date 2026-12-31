package com.zionhuang.innertube

import com.zionhuang.innertube.models.YouTubeClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Exercises [YouTube.player]'s client chain against a mock YouTube, so the parts that only
 * show up at runtime - client order, URL probing, and the visitorData retry - stay covered.
 */
class PlayerChainTest {

    private lateinit var originalInnerTube: InnerTube
    private var originalOnVisitorDataChanged: ((String) -> Unit)? = null
    private val calls = mutableListOf<String>()

    @Before
    fun setUp() {
        originalInnerTube = YouTube.innerTube
        originalOnVisitorDataChanged = YouTube.onVisitorDataChanged
    }

    @After
    fun tearDown() {
        YouTube.innerTube = originalInnerTube
        YouTube.onVisitorDataChanged = originalOnVisitorDataChanged
    }

    @Test
    fun visionOsIsAskedFirstAndUsed() = runBlocking {
        installMock(
            onPlayer = { ua, _ -> if (ua == VISIONOS_UA) okWith("https://media.test/visionos.webm") else null },
            onProbe = { HttpStatusCode.PartialContent },
        )
        YouTube.visitorData = "visitor-1"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("https://media.test/visionos.webm", response.streamingData!!.adaptiveFormats.first().url)
        // Probed the end of the 1000-byte track.
        assertEquals(listOf("player:101:1.02", "probe:bytes=984-999"), calls)
    }

    @Test
    fun cappedVisionOsFallsThroughToIos() = runBlocking {
        installMock(
            onPlayer = { ua, _ ->
                when (ua) {
                    VISIONOS_UA, VISIONOS_104_UA, VISIONOS_SAFARI_UA -> okWith("https://media.test/visionos.webm")
                    IOS_UA -> okWith("https://media.test/ios.webm")
                    else -> null
                }
            },
            onProbe = { url -> if (url.contains("/ios")) HttpStatusCode.PartialContent else HttpStatusCode.Forbidden },
        )
        YouTube.visitorData = "visitor-1"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("https://media.test/ios.webm", response.streamingData!!.adaptiveFormats.first().url)
        assertEquals(
            listOf(
                "player:101:1.02", "probe:bytes=984-999",
                "player:101:1.04", "probe:bytes=984-999",
                "player:101:1.02", "probe:bytes=984-999",
                "player:92:0.147.945",
                "player:5:21.03.2", "probe:bytes=984-999",
            ),
            calls,
        )
    }

    @Test
    fun visionOsRefusalFallsThroughToIosProducer() = runBlocking {
        installMock(
            onPlayer = { ua, _ ->
                when (ua) {
                    VISIONOS_UA, VISIONOS_104_UA, VISIONOS_SAFARI_UA ->
                        refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot")
                    IOS_PRODUCER_UA -> okWith("https://media.test/producer.m4a")
                    else -> null
                }
            },
            onProbe = { HttpStatusCode.PartialContent },
        )
        YouTube.visitorData = "visitor-1"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("https://media.test/producer.m4a", response.streamingData!!.adaptiveFormats.first().url)
        assertEquals(
            listOf(
                "player:101:1.02",
                "player:101:1.04",
                "player:101:1.02",
                "player:92:0.147.945", "probe:bytes=984-999",
            ),
            calls,
        )
    }

    @Test
    fun firstPlayableResponseIsReturnedWhenEveryProbeFails() = runBlocking {
        var served = 0
        installMock(
            onPlayer = { _, _ ->
                served++
                okWith("https://media.test/track$served.webm")
            },
            onProbe = { HttpStatusCode.Forbidden },
        )
        YouTube.visitorData = "visitor-1"

        val response = YouTube.player("video").getOrThrow()

        // VISIONOS's answer is kept as the fallback, not the last client's.
        assertEquals("https://media.test/track1.webm", response.streamingData!!.adaptiveFormats.first().url)
        // Six clients, then one visitor-less mint call; the mock issues no visitorData, so the
        // chain is not walked a second time and the first playable answer is returned.
        assertEquals(7, calls.count { it.startsWith("player:") })
        assertEquals("player:28:1.61.48", calls.last { it.startsWith("player:") })
    }

    @Test
    fun botCheckIsRetriedOnceWithFreshVisitorData() = runBlocking {
        val persisted = mutableListOf<String>()
        YouTube.onVisitorDataChanged = { persisted += it }
        installMock(
            onPlayer = { _, visitorData ->
                when (visitorData) {
                    "stale" -> refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot")
                    null -> refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot", visitorData = "fresh")
                    "fresh" -> okWith("https://media.test/visionos.webm")
                    else -> null
                }
            },
            onProbe = { HttpStatusCode.PartialContent },
        )
        YouTube.visitorData = "stale"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("https://media.test/visionos.webm", response.streamingData!!.adaptiveFormats.first().url)
        assertEquals("fresh", YouTube.visitorData)
        // The adopted visitorData is handed to the app so it can persist it.
        assertEquals(listOf("fresh"), persisted)
        // Six refused clients, one visitor-less mint call, then one successful VISIONOS call.
        assertEquals(8, calls.count { it.startsWith("player:") })
        // VISIONOS 1.02 is asked in both passes, plus the Safari identity shares the version.
        assertEquals(3, calls.count { it == "player:101:1.02" })
    }

    @Test
    fun botCheckDoesNotLoopWhenIssuedVisitorDataIsUnchanged() = runBlocking {
        installMock(
            onPlayer = { _, visitorData ->
                if (visitorData == null) {
                    refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot", visitorData = "stale")
                } else {
                    refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot")
                }
            },
            onProbe = { HttpStatusCode.Forbidden },
        )
        YouTube.visitorData = "stale"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("LOGIN_REQUIRED", response.playabilityStatus.status)
        assertEquals("stale", YouTube.visitorData)
        // Six refused clients plus the single mint call; no second walk of the chain.
        assertEquals(7, calls.count { it.startsWith("player:") })
    }

    @Test
    fun geoBlockIsReturnedWithoutVisitorRetry() = runBlocking {
        installMock(
            onPlayer = { _, _ ->
                refused("UNPLAYABLE", "The uploader has not made this video available in your country")
            },
            onProbe = { HttpStatusCode.Forbidden },
        )
        YouTube.visitorData = "visitor-1"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("UNPLAYABLE", response.playabilityStatus.status)
        assertEquals(6, calls.count { it.startsWith("player:") })
    }

    @Test
    fun allProbesFailRetriesWithFreshVisitorData() = runBlocking {
        val persisted = mutableListOf<String>()
        YouTube.onVisitorDataChanged = { persisted += it }
        installMock(
            onPlayer = { _, visitorData ->
                when (visitorData) {
                    "stale" -> okWith("https://media.test/stale.webm")
                    null -> refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot", visitorData = "fresh")
                    "fresh" -> okWith("https://media.test/fresh.webm")
                    else -> null
                }
            },
            onProbe = { url -> if (url.contains("/fresh")) HttpStatusCode.PartialContent else HttpStatusCode.Forbidden },
        )
        YouTube.visitorData = "stale"

        val response = YouTube.player("video").getOrThrow()

        assertEquals("https://media.test/fresh.webm", response.streamingData!!.adaptiveFormats.first().url)
        assertEquals("fresh", YouTube.visitorData)
        assertEquals(listOf("fresh"), persisted)
        // Six clients + six probes, the visitor-less mint call, then a fresh VISIONOS answer + probe.
        assertEquals(8, calls.count { it.startsWith("player:") })
        assertEquals(7, calls.count { it.startsWith("probe:") })
    }

    @Test
    fun probeReadsTheTailAndAccepts416() = runBlocking {
        val ranges = mutableListOf<String>()
        val engine = MockEngine { request ->
            ranges += request.headers[HttpHeaders.Range] ?: ""
            respond(
                content = ByteArray(0),
                status = if (ranges.size <= 2) HttpStatusCode.PartialContent else HttpStatusCode.RequestedRangeNotSatisfiable,
                headers = headersOf(HttpHeaders.ContentType, "audio/webm"),
            )
        }
        val innerTube = InnerTube(engine)

        assertTrue(innerTube.isStreamUrlPlayable("https://media.test/short.webm", "ua", 1000))
        assertTrue(innerTube.isStreamUrlPlayable("https://media.test/short.webm", "ua", 1000))
        // Without a length, fall back to 16 bytes a megabyte in (416 = shorter than the range).
        assertTrue(innerTube.isStreamUrlPlayable("https://media.test/short.webm", "ua", null))
        assertEquals(listOf("bytes=984-999", "bytes=984-999", "bytes=1048576-1048591"), ranges)
    }

    private fun installMock(
        onPlayer: (userAgent: String, visitorData: String?) -> String?,
        onProbe: (url: String) -> HttpStatusCode,
    ) {
        val engine = MockEngine { request ->
            if (request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/youtubei/v1/player")) {
                val clientName = request.headers["X-YouTube-Client-Name"] ?: ""
                val clientVersion = request.headers["X-YouTube-Client-Version"] ?: ""
                val userAgent = request.headers[HttpHeaders.UserAgent] ?: ""
                val visitorData = request.headers["X-Goog-Visitor-Id"]
                calls += "player:$clientName:$clientVersion"
                val body = onPlayer(userAgent, visitorData)
                if (body == null) {
                    respondError(HttpStatusCode.NotImplemented)
                } else {
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            } else {
                calls += "probe:${request.headers[HttpHeaders.Range]}"
                respond(
                    content = ByteArray(16),
                    status = onProbe(request.url.toString()),
                    headers = headersOf(HttpHeaders.ContentType, "audio/webm"),
                )
            }
        }
        YouTube.innerTube = InnerTube(engine)
    }

    private fun okWith(url: String, contentLength: Long = 1000): String =
        """{"responseContext":{},"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":251,"url":"$url","mimeType":"audio/webm; codecs=\"opus\"","bitrate":136544,"quality":"AUDIO_QUALITY_MEDIUM","contentLength":$contentLength}],"expiresInSeconds":21600}}"""

    private fun refused(status: String, reason: String, visitorData: String? = null): String =
        """{"responseContext":${if (visitorData != null) """{"visitorData":"$visitorData"}""" else "{}"},"playabilityStatus":{"status":"$status","reason":"$reason"}}"""

    private companion object {
        val VISIONOS_UA = YouTubeClient.VISIONOS.userAgent
        val VISIONOS_104_UA = YouTubeClient.VISIONOS_1_04.userAgent
        val VISIONOS_SAFARI_UA = YouTubeClient.VISIONOS_SAFARI.userAgent
        val IOS_UA = YouTubeClient.IOS.userAgent
        val IOS_PRODUCER_UA = YouTubeClient.IOS_PRODUCER.userAgent
    }
}
