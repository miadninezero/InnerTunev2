package com.zionhuang.innertube

import com.zionhuang.innertube.models.YouTubeClient
import com.zionhuang.innertube.models.YouTubeLocale
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class YouTubeClientContextTest {

    private val locale = YouTubeLocale(gl = "US", hl = "en")

    @Test
    fun visionOsContextCarriesVisionOsIdentity() {
        val client = YouTubeClient.VISIONOS
        val ctx = client.toContext(locale, "visitor")

        assertEquals("VISIONOS", ctx.client.clientName)
        assertEquals("101", client.clientId)
        assertEquals("1.02", ctx.client.clientVersion)
        assertEquals("visionOS", ctx.client.osName)
        assertEquals("2.3.21O5565d", ctx.client.osVersion)
        assertEquals("Apple", ctx.client.deviceMake)
        assertEquals("RealityDevice17,1", ctx.client.deviceModel)
        assertEquals("visitor", ctx.client.visitorData)
    }

    @Test
    fun visionOsClientIsAskedWithoutLogin() {
        assertFalse(YouTubeClient.VISIONOS.loginSupported)
        assertFalse(YouTubeClient.VISIONOS_1_04.loginSupported)
        assertFalse(YouTubeClient.VISIONOS_SAFARI.loginSupported)
    }

    @Test
    fun visionOsVariantsShareNameAndClientId() {
        assertEquals("VISIONOS", YouTubeClient.VISIONOS_1_04.clientName)
        assertEquals("101", YouTubeClient.VISIONOS_1_04.clientId)
        assertEquals("1.04", YouTubeClient.VISIONOS_1_04.clientVersion)
        assertEquals("VISIONOS", YouTubeClient.VISIONOS_SAFARI.clientName)
        assertEquals("101", YouTubeClient.VISIONOS_SAFARI.clientId)
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun webClientDoesNotSendVisionOsFields() {
        val ctx = YouTubeClient.WEB_REMIX.toContext(locale, "visitor")
        val json = Json { explicitNulls = false; encodeDefaults = true }.encodeToString(ctx)
        assertFalse(json.contains("osName"))
        assertFalse(json.contains("deviceMake"))
        assertFalse(json.contains("deviceModel"))
    }
}
