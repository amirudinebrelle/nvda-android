package org.talkingeye.nvda

import android.Manifest
import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

object DiagnosticLog {

    private const val MAX_LINES = 8000
    private const val MAX_EXIT_REASONS = 8
    private const val MAX_HISTORY_CHARS = 20000
    private const val MAX_LOGCAT_LINES = 1500
    private const val MAX_LOGCAT_LINE_CHARS = 600
    private const val CRASH_HISTORY_FILE = "crash_history.txt"
    private const val PREFS_FILE = "diagnostics"
    private const val KEY_LOG_LEVEL = "log_level_v2"

    enum class LogLevel(val key: String) {
        MINIMAL("minimal"),
        INFO("info"),
        DETAILED("detailed");

        companion object {
            fun fromKey(raw: String?): LogLevel =
                values().firstOrNull { it.key == raw?.trim()?.lowercase(Locale.US) } ?: DETAILED
        }
    }

    // The log also lives in a file, because a blind user cannot be asked to save a report before
    // closing the app: the phone keeps the file and the last run for him, at a fixed path.
    private const val LOG_DIR = "TalkingEye"
    private const val LOG_FILE = "talking-eye-log.txt"
    private const val PREVIOUS_FILE = "talking-eye-log-previous.txt"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var currentLevel: LogLevel = LogLevel.DETAILED

    @Volatile
    private var lastLineElapsedMs: Long = -1L

    private val lock = Any()
    private val lines = ArrayDeque<String>()
    private val lineFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val reportFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    /**
     * Start this run's log file. The run that just ended becomes the previous file, so one run's
     * fault and the run before it are both on the phone after a restart.
     */
    fun attach(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        currentLevel = LogLevel.fromKey(
            ctx.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).getString(KEY_LOG_LEVEL, null),
        )
        if (writer != null) {
            return
        }
        try {
            val file = logFile(context)
            file.parentFile?.mkdirs()
            val previous = File(file.parentFile, PREVIOUS_FILE)
            if (file.exists()) {
                try {
                    if (previous.exists()) {
                        previous.delete()
                    }
                    file.renameTo(previous)
                } catch (ignored: Throwable) {
                }
            }
            writer = BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), "UTF-8"))
            write("---- app started " + reportFormat.format(Date()) + " ----")
        } catch (problem: Throwable) {
            writer = null
        }
    }

    /** Where this run's log is: an ordinary file, at a path that does not change. */
    fun logFile(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(base, LOG_DIR), LOG_FILE)
    }

    fun previousLogFile(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(base, LOG_DIR), PREVIOUS_FILE)
    }

    /** The copy in the phone's Download folder, so it can be attached in any app. */
    fun downloadCopy(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        LOG_DIR + "/" + LOG_FILE,
    )

    fun downloadPreviousCopy(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        LOG_DIR + "/" + PREVIOUS_FILE,
    )

    fun paths(context: Context): String = buildString {
        append("this run: ").append(logFile(context).absolutePath)
        append("\nprevious run: ").append(previousLogFile(context).absolutePath)
        append("\ncopy in Downloads: ").append(downloadCopy().absolutePath)
    }

    private fun write(text: String) {
        try {
            val out = writer ?: return
            synchronized(lock) {
                out.write(text)
                out.write("\n")
                out.flush()
            }
        } catch (problem: Throwable) {
        }
    }

    /**
     * Keep a copy in the phone's Download folder. Android 10 and later only let an app write there
     * through MediaStore; older versions take a plain file. The copy is refreshed every few lines,
     * so the newest lines are there even if the app is killed without a clean close.
     */
    /** Persist and apply the active diagnostic logging level without requiring a restart. */
    @JvmStatic
    fun setLevel(levelKey: String) {
        val parsed = LogLevel.fromKey(levelKey)
        currentLevel = parsed
        appContext?.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_LOG_LEVEL, parsed.key)
            ?.apply()
        add("diagnostic log level -> " + parsed.key)
    }

    fun setLevel(context: Context, levelKey: String) {
        if (appContext == null) appContext = context.applicationContext
        setLevel(levelKey)
    }

    @JvmStatic
    fun getLevelKey(): String {
        val ctx = appContext
        if (ctx != null) {
            currentLevel = LogLevel.fromKey(
                ctx.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                    .getString(KEY_LOG_LEVEL, currentLevel.key),
            )
        }
        return currentLevel.key
    }

    fun getLevelKey(context: Context): String {
        if (appContext == null) appContext = context.applicationContext
        return getLevelKey()
    }

    fun isInfoEnabled(): Boolean = currentLevel.ordinal >= LogLevel.INFO.ordinal

    fun isDetailedEnabled(): Boolean = currentLevel.ordinal >= LogLevel.DETAILED.ordinal

    @JvmStatic
    fun info(line: String) {
        if (isInfoEnabled()) add(line)
    }

    @JvmStatic
    fun detailed(line: String) {
        if (isDetailedEnabled()) add("[detail] " + line)
    }

    /** Export any plain-text diagnostic body to the Downloads/TalkingEye folder. */
    private fun writeDownloadsText(context: Context, fileName: String, body: String): String {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + LOG_DIR)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri, "wt")?.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    LOG_DIR + "/" + fileName,
                ).absolutePath
            } else {
                val hasPermission = context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
                val target = if (hasPermission) {
                    File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        LOG_DIR + "/" + fileName,
                    )
                } else {
                    File(
                        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                        "$LOG_DIR/$fileName",
                    )
                }
                target.parentFile?.mkdirs()
                target.writeText(body)
                target.absolutePath
            }
        } catch (problem: Throwable) {
            LocaleHelper.localizedContext(context).getString(R.string.log_export_failed_reason, problem.javaClass.simpleName)
        }
    }

    /** Save the full diagnostic report (exit reasons, crashes, logcat, app log) to Downloads. */
    fun saveReportToDownloads(context: Context): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "talking-eye-nvda-report-$stamp.txt"
        val report = buildReport(context)
        return writeDownloadsText(context, fileName, report)
    }

    /** Copy the log to the Download folder only when the user asks for it, and say what it holds. */
    fun exportToDownloads(context: Context): String {
        val loc = LocaleHelper.localizedContext(context)
        return try {
            val source = logFile(context)
            if (!source.exists()) {
                loc.getString(R.string.log_empty)
            } else {
                val header = "# Talking Eye log (level: ${currentLevel.key}). May contain opened app/file names and error details.\n" +
                    "# Does not contain sensitive read text, passwords, or keystrokes.\n"
                writeDownloadsText(context, LOG_FILE, header + source.readText())
            }
        } catch (problem: Throwable) {
            loc.getString(R.string.log_export_failed)
        }
    }

    @JvmStatic
    fun add(line: String) {
        val elapsed = SystemClock.elapsedRealtime()
        val now = Date()
        val stamp: String
        val stamped: String
        synchronized(lock) {
            val delta = if (lastLineElapsedMs < 0L) 0L else (elapsed - lastLineElapsedMs).coerceAtLeast(0L)
            lastLineElapsedMs = elapsed
            stamp = lineFormat.format(now)
            stamped = "$stamp [+${delta}ms] $line @$stamp"
            lines.addLast(stamped)
            while (lines.size > MAX_LINES) {
                lines.removeFirst()
            }
        }
        write(stamped)
        // Nothing is copied to shared storage on its own any more: the file stays app-private
        // until the user asks for a copy, because the log can describe what was on his screen.
    }

    fun clear() {
        synchronized(lock) {
            lines.clear()
        }
    }

    /** Clear in-memory lines and reset the active log file cleanly for a fresh diagnostic capture. */
    fun clearAll(context: Context) {
        synchronized(lock) {
            lines.clear()
            try {
                writer?.close()
            } catch (_: Throwable) {
            }
            writer = null
            try {
                val file = logFile(context)
                if (file.exists()) file.delete()
                file.parentFile?.mkdirs()
                writer = BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), "UTF-8"))
                writer?.write("---- log cleared " + reportFormat.format(Date()) + " level=" + currentLevel.key + " ----\n")
                writer?.flush()
            } catch (_: Throwable) {
            }
        }
    }

    fun rememberCrash(context: Context, details: String) {
        try {
            val stamp = synchronized(lock) { reportFormat.format(Date()) }
            val file = File(context.filesDir, CRASH_HISTORY_FILE)
            val existing = if (file.exists()) file.readText() else ""
            val combined = existing + "---- crash seen at " + stamp + " ----\n" + details + "\n"
            file.writeText(combined.takeLast(MAX_HISTORY_CHARS))
        } catch (ignored: Throwable) {
        }
    }

    fun buildReport(context: Context): String {
        val builder = StringBuilder()

        builder.append("== log files ==\n")
        builder.append(paths(context)).append("\n\n")

        synchronized(lock) {
            builder.append("created=").append(reportFormat.format(Date())).append('\n')
            builder.append("logLevel=").append(currentLevel.key).append('\n')
            builder.append("device=").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL).append('\n')
            builder.append("android=").append(Build.VERSION.RELEASE)
                .append(" sdk=").append(Build.VERSION.SDK_INT).append('\n')
            builder.append("lines=").append(lines.size).append('\n')
        }

        builder.append("\n== process exit reasons ==\n")
        builder.append(exitReasons(context))

        builder.append("\n== crash history ==\n")
        builder.append(readCrashHistory(context))

        builder.append("\n== system crash buffer (own app) ==\n")
        builder.append(readLogcat("-b", "crash", "-d", "-v", "time"))

        builder.append("\n== system log (own app) ==\n")
        builder.append(
            readLogcat("-d", "-v", "time", "-s", "AndroidRuntime:E", "System.err:W", "TalkingEye:V")
        )

        builder.append("\n== log ==\n")
        synchronized(lock) {
            for (line in lines) {
                builder.append(line).append('\n')
            }
        }

        return builder.toString()
    }

    private fun readLogcat(vararg args: String): String {
        return try {
            val command = ArrayList<String>()
            command.add("logcat")
            command.addAll(args.toList())

            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val tail = ArrayDeque<String>()

            process.inputStream.bufferedReader().useLines { sequence ->
                for (line in sequence) {
                    tail.addLast(line.take(MAX_LOGCAT_LINE_CHARS))
                    while (tail.size > MAX_LOGCAT_LINES) {
                        tail.removeFirst()
                    }
                }
            }
            process.destroy()

            if (tail.isEmpty()) {
                "empty\n"
            } else {
                tail.joinToString("\n", postfix = "\n")
            }
        } catch (problem: Throwable) {
            "failed: " + problem.javaClass.simpleName + ": " + problem.message + "\n"
        }
    }

    private fun readCrashHistory(context: Context): String {
        return try {
            val file = File(context.filesDir, CRASH_HISTORY_FILE)
            if (file.exists()) file.readText() else "none\n"
        } catch (problem: Throwable) {
            "unreadable\n"
        }
    }

    private fun exitReasons(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "needs Android 11\n"

        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return "unavailable\n"

        val infos = try {
            manager.getHistoricalProcessExitReasons(null, 0, MAX_EXIT_REASONS)
        } catch (problem: Throwable) {
            return "failed: " + problem.javaClass.simpleName + "\n"
        }

        if (infos.isEmpty()) return "none\n"

        val builder = StringBuilder()
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        for (info in infos) {
            builder.append(format.format(Date(info.timestamp)))
                .append(" reason=").append(reasonName(info.reason))
                .append(" status=").append(info.status)
                .append(" importance=").append(info.importance)
                .append(" process=").append(info.processName)
                .append(" desc=").append(info.description)
                .append('\n')
        }

        return builder.toString()
    }

    private fun reasonName(reason: Int): String {
        return when (reason) {
            1 -> "EXIT_SELF"
            2 -> "SIGNALED"
            3 -> "LOW_MEMORY"
            4 -> "CRASH"
            5 -> "CRASH_NATIVE"
            6 -> "ANR"
            7 -> "INITIALIZATION_FAILURE"
            8 -> "PERMISSION_CHANGE"
            9 -> "EXCESSIVE_RESOURCE_USAGE"
            10 -> "USER_REQUESTED"
            11 -> "USER_STOPPED"
            12 -> "DEPENDENCY_DIED"
            13 -> "OTHER"
            14 -> "FREEZER"
            15 -> "PACKAGE_STATE_CHANGE"
            16 -> "PACKAGE_UPDATED"
            else -> "UNKNOWN($reason)"
        }
    }
}