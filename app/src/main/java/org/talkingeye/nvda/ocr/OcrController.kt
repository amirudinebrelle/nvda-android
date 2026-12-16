package org.talkingeye.nvda.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import org.json.JSONArray
import org.talkingeye.nvda.DiagnosticLog
import org.talkingeye.nvda.GesturePrefs
import org.talkingeye.nvda.R
import org.talkingeye.nvda.ScreenCurtain
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates Android screen/node capture, dynamic model catalog sync/downloads,
 * and low-latency background PP-OCR inference via ONNX Runtime.
 */
internal class OcrController(private val context: Context) {

    private val appContext = context.applicationContext
    private val modelsDir = File(appContext.filesDir, OcrModelCatalog.MODELS_DIR_NAME).apply { mkdirs() }
    private val catalogCacheFile = File(appContext.filesDir, OcrModelCatalog.CATALOG_CACHE_NAME)
    private val engine = OcrEngine(modelsDir, preferNnapi = true)
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "talkingeye-ocr").apply { isDaemon = true }
    }
    private val busy = AtomicBoolean(false)

    fun warmCatalogAsync() {
        worker.execute {
            ensureCatalogLoaded()
        }
    }

    fun recognizeScreenOrRegion(
        curtain: ScreenCurtain?,
        windowId: Int,
        cropBounds: Rect?,
        speak: (String) -> Unit,
    ) {
        if (!busy.compareAndSet(false, true)) {
            speak(appContext.getString(R.string.ocr_busy))
            return
        }
        if (curtain == null) {
            busy.set(false)
            speak(appContext.getString(R.string.ocr_unavailable))
            return
        }
        curtain.captureWithCurtainHandled(windowId) { rawBitmap ->
            if (rawBitmap == null) {
                busy.set(false)
                speak(appContext.getString(R.string.ocr_capture_failed))
                return@captureWithCurtainHandled
            }
            worker.execute {
                try {
                    runPipelineOnBitmap(rawBitmap, cropBounds, speak)
                } finally {
                    try {
                        rawBitmap.recycle()
                    } catch (_: Throwable) {
                    }
                    busy.set(false)
                }
            }
        }
    }

    private fun runPipelineOnBitmap(
        bitmap: Bitmap,
        cropBounds: Rect?,
        speak: (String) -> Unit,
    ) {
        val t0 = System.nanoTime()
        val cropRect = cropBounds?.let { b ->
            Rect(
                b.left.coerceIn(0, bitmap.width - 1),
                b.top.coerceIn(0, bitmap.height - 1),
                b.right.coerceIn(1, bitmap.width),
                b.bottom.coerceIn(1, bitmap.height),
            )
        }?.takeIf { it.width() >= 4 && it.height() >= 4 }

        val targetW = cropRect?.width() ?: bitmap.width
        val targetH = cropRect?.height() ?: bitmap.height
        val startX = cropRect?.left ?: 0
        val startY = cropRect?.top ?: 0

        val argb = IntArray(targetW * targetH)
        bitmap.getPixels(argb, 0, targetW, startX, startY, targetW, targetH)

        val entries = ensureCatalogLoaded()
        val downloadedIds = scanDownloadedModelIds()
        val wantedLang = GesturePrefs.ocrLanguage(appContext)
        val selection = OcrModelCatalog.resolveSelection(
            entries = entries,
            requestedLanguage = wantedLang,
            locale = Locale.getDefault(),
            downloadedIds = downloadedIds,
        )

        val detEntry = selection.detModel
        if (detEntry == null || selection.recModels.isEmpty()) {
            speak(appContext.getString(R.string.ocr_catalog_missing))
            return
        }

        val detFile = ensureModelDownloaded(detEntry, speak) ?: return
        val recSpecs = ArrayList<Pair<OcrModelCatalog.ModelEntry, File>>(selection.recModels.size)
        for (recEntry in selection.recModels) {
            val file = ensureModelDownloaded(recEntry, speak)
            if (file != null) recSpecs.add(recEntry to file)
        }
        if (recSpecs.isEmpty()) {
            speak(appContext.getString(R.string.ocr_download_failed))
            return
        }

        val result = try {
            engine.recognizeArgb(argb, targetW, targetH, detFile, recSpecs)
        } catch (t: Throwable) {
            DiagnosticLog.add("ocr inference failed: ${t.javaClass.simpleName}: ${t.message}")
            speak(appContext.getString(R.string.ocr_failed))
            return
        }

        val totalMs = (System.nanoTime() - t0) / 1_000_000L
        DiagnosticLog.info(
            "ocr done lines=${result.lines.size} detMs=${result.detMs} recMs=${result.recMs} totalMs=$totalMs models=${result.modelsUsed.joinToString(",")}",
        )
        if (result.text.isBlank()) {
            speak(appContext.getString(R.string.ocr_no_text))
        } else {
            speak(result.text)
        }
    }

    private fun ensureCatalogLoaded(): List<OcrModelCatalog.ModelEntry> {
        val local = OcrModelCatalog.loadCachedOrEmpty(catalogCacheFile, modelsDir)
        if (local.any { it.task == "det" } && local.any { it.task == "rec" }) {
            return local
        }
        return try {
            OcrModelCatalog.refreshCatalogFromNetwork(catalogCacheFile)
        } catch (t: Throwable) {
            DiagnosticLog.detailed("ocr catalog fetch failed: ${t.javaClass.simpleName}: ${t.message}")
            local
        }
    }

    private fun scanDownloadedModelIds(): Set<String> {
        return OcrModelCatalog.scanLocalModels(modelsDir).mapTo(HashSet()) { it.id }
    }

    private fun ensureModelDownloaded(
        entry: OcrModelCatalog.ModelEntry,
        speak: (String) -> Unit,
    ): File? {
        if (entry.url.startsWith("file:", ignoreCase = true)) {
            val localFile = File(URL(entry.url).toURI())
            return localFile.takeIf { it.isFile && it.length() > 0L }
        }
        val targetFile = File(modelsDir, "${entry.id}.onnx")
        if (engine.isModelFileValid(targetFile, entry.sha256)) {
            return targetFile
        }
        speak(appContext.getString(R.string.ocr_downloading_model, entry.displayName))
        DiagnosticLog.info("ocr downloading ${entry.id} from ${entry.url}")
        return try {
            downloadFileAtomic(entry.url, targetFile)
            if (!engine.isModelFileValid(targetFile, entry.sha256)) {
                targetFile.delete()
                speak(appContext.getString(R.string.ocr_download_failed))
                null
            } else {
                targetFile
            }
        } catch (t: Throwable) {
            DiagnosticLog.add("ocr download failed ${entry.id}: ${t.javaClass.simpleName}: ${t.message}")
            speak(appContext.getString(R.string.ocr_download_failed))
            null
        }
    }

    private fun downloadFileAtomic(urlString: String, target: File) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TalkingEye-NVDA-Android")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            conn.disconnect()
            if (tmp.exists()) tmp.delete()
        }
    }

    fun close() {
        worker.shutdownNow()
        engine.close()
    }

    companion object {

        @JvmStatic
        fun availableLanguagesJson(context: Context): String {
            val app = context.applicationContext
            val dir = File(app.filesDir, OcrModelCatalog.MODELS_DIR_NAME)
            val cache = File(app.filesDir, OcrModelCatalog.CATALOG_CACHE_NAME)
            val entries = OcrModelCatalog.loadCachedOrEmpty(cache, dir)
            val arr = JSONArray()
            arr.put(
                JSONArray().apply {
                    put("auto")
                    put(app.getString(R.string.ocr_lang_auto))
                },
            )
            val seen = HashSet<String>()
            entries.filter { it.task == "rec" }
                .distinctBy { it.langTag }
                .sortedBy { it.displayName.lowercase(Locale.ROOT) }
                .forEach { entry ->
                    if (seen.add(entry.langTag)) {
                        arr.put(
                            JSONArray().apply {
                                put(entry.langTag)
                                put(entry.displayName)
                            },
                        )
                    }
                }
            return arr.toString()
        }
    }
}
