package com.zionhuang.music.utils

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import org.json.JSONObject

object Updater {
    /**
     * This fork's release feed. The upstream InnerTune repo is not used: its versions
     * (0.5.10+) don't line up with ours and its APK would overwrite this fork.
     */
    const val RELEASES_URL = "https://github.com/miadninezero/InnerTunev2/releases/latest"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/miadninezero/InnerTunev2/releases/latest"

    private val VERSION_CORE = Regex("""\d+(?:\.\d+)*""")

    private val client = HttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

    var lastCheckTime = -1L
        private set

    /**
     * Version name of the installed package, read from PackageManager. Do not fall back to
     * the generated BuildConfig constant: Gradle emits it as a compile-time constant that
     * Kotlin inlines into every call site, so an incremental build after a version bump can
     * keep the previous string in already-compiled classes while the manifest carries the new
     * one (v0.5.14 shipped that way and kept offering an update for itself).
     * PackageManager is the installed truth; "unknown" is only a should-never-happen guard.
     */
    @Suppress("DEPRECATION")
    fun currentVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"

    /**
     * Returns the latest release version of this fork as `X.Y.Z` (the leading `v` of the
     * GitHub tag is stripped so it can be compared with [currentVersion]).
     */
    suspend fun getLatestVersionName(): Result<String> = runCatching {
        val response = client.get(LATEST_RELEASE_API) {
            // GitHub rejects API requests without a User-Agent.
            header(HttpHeaders.UserAgent, "InnerTunev2-Android")
            header(HttpHeaders.Accept, "application/vnd.github+json")
        }
        check(response.status.isSuccess()) { "GitHub API returned HTTP ${response.status.value}" }
        val json = JSONObject(response.bodyAsText())
        val tag = json.optString("tag_name").ifBlank { json.optString("name") }
        val versionName = normalizeVersion(tag)
        require(versionName.isNotEmpty()) { "Latest release has no version tag" }
        lastCheckTime = System.currentTimeMillis()
        versionName
    }

    /** Extracts the dotted numeric core: `v0.5.12-beta.1` -> `0.5.12`, `InnerTune v0.5.14` -> `0.5.14`. */
    fun normalizeVersion(version: String): String =
        VERSION_CORE.find(version.trim())?.value.orEmpty()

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

    private fun versionParts(version: String): List<Int> {
        val normalized = normalizeVersion(version)
        if (normalized.isEmpty()) return emptyList()
        return normalized.split('.').map { it.toIntOrNull() ?: return emptyList() }
    }
}
