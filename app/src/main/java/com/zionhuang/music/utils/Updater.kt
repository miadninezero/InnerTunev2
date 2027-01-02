package com.zionhuang.music.utils

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object Updater {
    /**
     * This fork's release feed. The upstream InnerTune repo is not used: its versions
     * (0.5.10+) don't line up with ours and its APK would overwrite this fork.
     */
    const val RELEASES_URL = "https://github.com/miadninezero/InnerTunev2/releases/latest"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/miadninezero/InnerTunev2/releases/latest"
    private const val USER_AGENT = "InnerTunev2-Android"

    private val VERSION_CORE = Regex("""\d+(?:\.\d+)*""")

    private val client = HttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

    /** OkHttp streams the APK straight to disk (no 25 MB in-memory buffer). */
    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    data class UpdateAsset(
        val name: String,
        val downloadUrl: String,
        val size: Long = 0L,
    )

    data class ReleaseInfo(
        val version: String,
        val assets: List<UpdateAsset> = emptyList(),
    )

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

    /** Version code of the installed package, read from PackageManager (see [currentVersion]). */
    @Suppress("DEPRECATION")
    fun currentVersionCode(context: Context): Long =
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        }.getOrDefault(-1L)

    /**
     * Returns the latest release version of this fork as `X.Y.Z` (the leading `v` of the
     * GitHub tag is stripped so it can be compared with [currentVersion]).
     */
    suspend fun getLatestVersionName(): Result<String> = getLatestRelease().map { it.version }

    /** Latest GitHub release for this fork: normalized version plus its downloadable assets. */
    suspend fun getLatestRelease(): Result<ReleaseInfo> = runCatching {
        val response = client.get(LATEST_RELEASE_API) {
            // GitHub rejects API requests without a User-Agent.
            header(HttpHeaders.UserAgent, USER_AGENT)
            header(HttpHeaders.Accept, "application/vnd.github+json")
        }
        check(response.status.isSuccess()) { "GitHub API returned HTTP ${response.status.value}" }
        val json = JSONObject(response.bodyAsText())
        val tag = json.optString("tag_name").ifBlank { json.optString("name") }
        val versionName = normalizeVersion(tag)
        require(versionName.isNotEmpty()) { "Latest release has no version tag" }
        val assetsArray = json.optJSONArray("assets") ?: JSONArray()
        val assets = (0 until assetsArray.length()).mapNotNull { index ->
            val asset = assetsArray.optJSONObject(index) ?: return@mapNotNull null
            val url = asset.optString("browser_download_url")
            val name = asset.optString("name")
            if (url.isBlank() || name.isBlank()) {
                null
            } else {
                UpdateAsset(name = name, downloadUrl = url, size = asset.optLong("size"))
            }
        }
        lastCheckTime = System.currentTimeMillis()
        ReleaseInfo(version = versionName, assets = assets)
    }

    /**
     * Picks the APK for this device's CPU. Assets are named `InnerTune-<version>-<abi>.apk`
     * (or the old `app-release.apk` universal fallback).
     */
    fun selectApkAsset(
        assets: List<UpdateAsset>,
        abis: List<String> = Build.SUPPORTED_ABIS.toList(),
    ): UpdateAsset? {
        for (abi in abis) {
            val match = assets.firstOrNull { asset ->
                val name = asset.name.lowercase()
                name.endsWith("-$abi.apk") || name.endsWith("-$abi-release.apk")
            }
            if (match != null) return match
        }
        return assets.firstOrNull { it.name.equals("app-release.apk", ignoreCase = true) }
    }

    /** Downloads [asset] into `cacheDir/updates` and returns the completed APK file. */
    suspend fun downloadUpdate(
        context: Context,
        asset: UpdateAsset,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { if (it.isFile) it.delete() }
            val target = File(dir, asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            val part = File(dir, "${target.name}.part")

            val request = Request.Builder()
                .url(asset.downloadUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("GitHub returned HTTP ${response.code}")
                val body = response.body ?: error("Empty download response")
                body.byteStream().use { input ->
                    part.outputStream().use { output -> input.copyTo(output) }
                }
            }

            val downloaded = part.length()
            if (asset.size > 0 && downloaded != asset.size) {
                part.delete()
                error("Download incomplete ($downloaded of ${asset.size} bytes)")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) error("Could not finalize the downloaded file")
            target
        }
    }

    /**
     * True when the APK is for this package and is signed by the same certificate as the
     * installed app. Never install an update that fails this check.
     */
    fun verifyUpdateSignature(context: Context, apkFile: File): Boolean = runCatching {
        val pm = context.packageManager
        val flags = signingFlags()
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = pm.getPackageInfo(context.packageName, flags)
        val installedCerts = certificates(installed)
        val archiveCerts = certificates(archive)
        installedCerts.isNotEmpty() &&
            archiveCerts.isNotEmpty() &&
            archiveCerts.all { candidate -> installedCerts.any { it.contentEquals(candidate) } }
    }.getOrDefault(false)

    /** Android 8+ requires the user to allow "install unknown apps" for this app. */
    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /**
     * Hands [apkFile] to the system package installer as a full-install session. The system
     * asks the user to confirm; [UpdateInstallReceiver] handles the result.
     */
    fun installUpdate(context: Context, apkFile: File): Result<Unit> = runCatching {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apkFile.length())
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            apkFile.inputStream().use { input ->
                session.openWrite("base.apk", 0, apkFile.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val statusIntent = Intent(context, UpdateInstallReceiver::class.java)
                .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, statusIntent, flags)
            session.commit(pendingIntent.intentSender)
        }
    }

    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): List<ByteArray> {
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptyList()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory ?: return emptyList()
            }
        } else {
            info.signatures ?: return emptyList()
        }
        return signers.map { it.toByteArray() }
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
