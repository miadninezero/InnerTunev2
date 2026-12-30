package com.zionhuang.music.utils

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import org.json.JSONObject

object Updater {
    /**
     * This fork's release feed. The upstream InnerTune repo is not used: its versions
     * (0.5.10+) don't line up with ours and its APK would overwrite this fork.
     */
    const val RELEASES_URL = "https://github.com/miadninezero/InnerTunev2/releases/latest"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/miadninezero/InnerTunev2/releases/latest"

    private val client = HttpClient()
    var lastCheckTime = -1L
        private set

    /**
     * Returns the latest release version of this fork as `X.Y.Z` (the leading `v` of the
     * GitHub tag is stripped so it can be compared with [com.zionhuang.music.BuildConfig.VERSION_NAME]).
     */
    suspend fun getLatestVersionName(): Result<String> = runCatching {
        val response = client.get(LATEST_RELEASE_API).bodyAsText()
        val json = JSONObject(response)
        val tag = json.optString("tag_name").ifBlank { json.optString("name") }
        val versionName = normalizeVersion(tag)
        require(versionName.isNotEmpty()) { "Latest release has no version tag" }
        lastCheckTime = System.currentTimeMillis()
        versionName
    }

    fun normalizeVersion(version: String): String =
        version.trim().trimStart('v', 'V').substringBefore('-').substringBefore('+')

    /** True when [latest] is a strictly newer dotted version than [current] (`0.5.11` > `0.5.9`). */
    fun isNewerVersion(latest: String, current: String): Boolean {
        val latestParts = versionParts(latest)
        val currentParts = versionParts(current)
        if (latestParts.isEmpty() || currentParts.isEmpty()) return false
        val size = maxOf(latestParts.size, currentParts.size)
        for (i in 0 until size) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun versionParts(version: String): List<Int> =
        normalizeVersion(version).split('.').mapNotNull { it.toIntOrNull() }
}
