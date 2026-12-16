package org.talkingeye.nvda

import android.content.Context
import java.io.File

/**
 * Copies the eSpeak NG data out of the APK assets into the app's files directory.
 *
 * eSpeak wants a real directory path, not an asset stream, so the data has to exist on disk
 * before the driver initialises. The copy is done once: a marker file records a finished
 * copy, and an interrupted copy is written to a temporary directory and renamed, so a killed
 * process can never leave a half-populated data directory that eSpeak would then read.
 */
object EspeakData {

    private const val ASSET_DIR = "espeak-ng-data"
    private const val MARKER = ".complete"

    @JvmStatic
    @Synchronized
    fun ensure(context: Context): String {
        val baseDir = DeviceStorage.deviceFilesDir(context)
        val target = File(baseDir, ASSET_DIR)
        if (File(target, MARKER).exists()) return target.absolutePath

        val staging = File(baseDir, "$ASSET_DIR.new")
        if (staging.exists()) {
            // Left over from an interrupted copy. It is ours, inside our own files dir.
            staging.deleteRecursively()
        }
        staging.mkdirs()

        var files = 0
        var bytes = 0L
        try {
            val names = context.assets.list(ASSET_DIR) ?: emptyArray()
            if (names.isEmpty()) {
                DiagnosticLog.add("EspeakData: assets/$ASSET_DIR is empty")
                return ""
            }
            for (name in names) {
                val source = "$ASSET_DIR/$name"
                val destination = File(staging, name)
                if (isDirectory(context, source)) {
                    val copied = copyDirectory(context, source, destination)
                    files += copied.first
                    bytes += copied.second
                } else {
                    bytes += copyFile(context, source, destination)
                    files++
                }
            }
            File(staging, MARKER).writeText("1")
        } catch (problem: Throwable) {
            DiagnosticLog.add("EspeakData: copy failed: ${problem.javaClass.simpleName}: ${problem.message}")
            return ""
        }

        if (target.exists()) {
            // A partial copy from an older version. Move it aside instead of deleting, so
            // nothing the user has is ever destroyed by a failed upgrade.
            val old = File(baseDir, "$ASSET_DIR.old")
            if (old.exists()) old.deleteRecursively()
            target.renameTo(old)
        }
        if (!staging.renameTo(target)) {
            DiagnosticLog.add("EspeakData: rename failed")
            return ""
        }
        DiagnosticLog.add("EspeakData: copied $files files, $bytes bytes to ${target.absolutePath}")
        return target.absolutePath
    }

    @JvmStatic
    fun isReady(context: Context): Boolean =
        File(File(DeviceStorage.deviceFilesDir(context), ASSET_DIR), MARKER).exists()

    private fun isDirectory(context: Context, assetPath: String): Boolean {
        return try {
            val children = context.assets.list(assetPath)
            children != null && children.isNotEmpty()
        } catch (problem: Throwable) {
            false
        }
    }

    private fun copyDirectory(context: Context, assetPath: String, destination: File): Pair<Int, Long> {
        destination.mkdirs()
        var files = 0
        var bytes = 0L
        val names = context.assets.list(assetPath) ?: return files to bytes
        for (name in names) {
            val childAsset = "$assetPath/$name"
            val childTarget = File(destination, name)
            if (isDirectory(context, childAsset)) {
                val copied = copyDirectory(context, childAsset, childTarget)
                files += copied.first
                bytes += copied.second
            } else {
                bytes += copyFile(context, childAsset, childTarget)
                files++
            }
        }
        return files to bytes
    }

    private fun copyFile(context: Context, assetPath: String, destination: File): Long {
        destination.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            destination.outputStream().use { output ->
                return input.copyTo(output)
            }
        }
    }
}
