package com.zionhuang.music.utils

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.zionhuang.music.BuildConfig
import timber.log.Timber
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * File-backed log store.
 *
 * - Everything logged through [Timber] (the [LoggingTree] planted in App) is appended to rotating
 *   files under filesDir/logs: `current.log` plus up to [MAX_BACKUPS] older files (512 KB each).
 * - Logs live in filesDir (not cacheDir) so the OS does not evict them before an export.
 * - Crash traces and explicit service/library logs go through [appendToLiveFile] as well.
 * - Exports include app/device metadata, all on-disk files (oldest to newest) and the in-memory
 *   session buffer (for entries logged before the files were created).
 */
object LogBuffer {
    private val lock = ReentrantLock()
    private val buffer = ArrayDeque<String>()
    private const val MAX_LINES = 2000

    private const val LOG_DIR = "logs"
    private const val LIVE_LOG_FILE_NAME = "current.log"
    private const val MAX_FILE_BYTES = 512 * 1024L
    private const val MAX_BACKUPS = 2
    private const val MAX_EXPORT_CHARS = 1_500_000

    /** In-memory only ring buffer entry; does not touch the disk. */
    fun append(tag: String, level: String, message: String, throwable: Throwable? = null) {
        val entry = formatEntry(tag, level, message, throwable)
        lock.withLock {
            buffer.addLast(entry)
            while (buffer.size > MAX_LINES) buffer.removeFirst()
        }
    }

    /** Appends one entry to the in-memory ring buffer and the on-disk rotating log. */
    fun appendToLiveFile(
        context: Context,
        tag: String,
        level: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        val entry = formatEntry(tag, level, message, throwable)
        val dir = liveLogDir(context)
        lock.withLock {
            buffer.addLast(entry)
            while (buffer.size > MAX_LINES) buffer.removeFirst()
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, LIVE_LOG_FILE_NAME)
                rotateIfNeeded(dir, file)
                file.appendText(entry + System.lineSeparator())
            }
        }
    }

    private fun formatEntry(tag: String, level: String, message: String, throwable: Throwable?): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val header = "$timestamp [$level/$tag] [${Thread.currentThread().name}] $message"
        if (throwable == null) return header
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return header + System.lineSeparator() + sw.toString().trimEnd()
    }

    /** Shifts `current.log` -> `.1` -> `.2` once the active file grows past [MAX_FILE_BYTES]. */
    private fun rotateIfNeeded(dir: File, file: File) {
        if (!file.exists() || file.length() <= MAX_FILE_BYTES) return
        File(dir, "$LIVE_LOG_FILE_NAME.$MAX_BACKUPS").delete()
        for (i in MAX_BACKUPS - 1 downTo 1) {
            val older = File(dir, "$LIVE_LOG_FILE_NAME.$i")
            if (older.exists()) older.renameTo(File(dir, "$LIVE_LOG_FILE_NAME.${i + 1}"))
        }
        file.renameTo(File(dir, "$LIVE_LOG_FILE_NAME.1"))
    }

    fun liveLogDir(context: Context): File = File(context.filesDir, LOG_DIR)

    fun liveLogFile(context: Context): File = File(liveLogDir(context), LIVE_LOG_FILE_NAME)

    fun dumpToFile(context: Context): File {
        val dir = File(context.cacheDir, LOG_DIR)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "inner_tune_log_${System.currentTimeMillis()}.txt")
        val liveDir = liveLogDir(context)

        val export = StringBuilder()
        export.appendLine("InnerTune log export - ${Date()}")
        export.appendLine("App: ${Updater.currentVersion(context)} (${Updater.currentVersionCode(context)})")
        export.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        export.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")

        val onDisk = buildList {
            for (i in MAX_BACKUPS downTo 1) {
                val f = File(liveDir, "$LIVE_LOG_FILE_NAME.$i")
                if (f.exists()) add(f)
            }
            val current = File(liveDir, LIVE_LOG_FILE_NAME)
            if (current.exists()) add(current)
        }
        if (onDisk.isNotEmpty()) {
            export.appendLine()
            export.appendLine("----- on-disk logs (oldest first) -----")
            for (f in onDisk) {
                runCatching { export.append(f.readText()) }
                    .onFailure { export.appendLine("<unreadable ${f.name}: ${it.message}>") }
                if (export.isNotEmpty() && export.last() != '\n') export.appendLine()
            }
        }

        lock.withLock {
            if (buffer.isNotEmpty()) {
                export.appendLine()
                export.appendLine("----- session buffer -----")
                buffer.forEach { export.appendLine(it) }
            }
            val text = export.toString()
            file.printWriter().use { pw ->
                pw.print(if (text.length > MAX_EXPORT_CHARS) text.takeLast(MAX_EXPORT_CHARS) else text)
            }
        }
        return file
    }

    fun clear() {
        lock.withLock { buffer.clear() }
    }

    fun exportAndShare(context: Context) {
        val file = dumpToFile(context)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // startActivity requires an Activity context; caller should use Context.startActivity
        context.startActivity(Intent.createChooser(share, "Share logs").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Timber tree that mirrors every log call into the persistent [LogBuffer] store.
 * Debug builds also print to logcat (including stack traces); release builds only persist to file.
 */
class LoggingTree(context: Context, private val minPriority: Int = Log.INFO) : Timber.Tree() {
    private val appContext = context.applicationContext

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority < minPriority) return
        val level = when (priority) {
            Log.VERBOSE -> "V"
            Log.DEBUG -> "D"
            Log.INFO -> "I"
            Log.WARN -> "W"
            Log.ERROR -> "E"
            Log.ASSERT -> "A"
            else -> "?"
        }
        val finalTag = tag ?: "InnerTune"
        if (BuildConfig.DEBUG) {
            runCatching {
                Log.println(priority, finalTag, message)
                if (t != null) Log.println(priority, finalTag, Log.getStackTraceString(t))
            }
        }
        LogBuffer.appendToLiveFile(appContext, finalTag, level, message, t)
    }
}
