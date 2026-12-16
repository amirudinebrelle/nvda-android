package org.talkingeye.nvda.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest

/**
 * Pure Kotlin ONNX Runtime inference engine for PP-OCR detection + multi-script recognition.
 *
 * Designed for low latency on mobile hardware:
 * - Reuses warm in-memory `OrtSession` instances across OCR calls.
 * - Introspects each recognition model's tensor shape (`C`, `H`) and embedded `character`
 *   dictionary directly from ONNX metadata (zero model/language hardcoding).
 * - Uses NNAPI hardware acceleration on Android when supported, falling back cleanly to
 *   multi-threaded CPU / XNNPACK.
 */
internal class OcrEngine(
    private val modelsDir: File,
    private val preferNnapi: Boolean = true,
) : Closeable {

    data class LineResult(
        val text: String,
        val confidence: Float,
        val box: OcrPostProcessor.TextBox,
        val langTag: String,
    )

    data class OcrResult(
        val text: String,
        val lines: List<LineResult>,
        val detMs: Long,
        val recMs: Long,
        val modelsUsed: List<String>,
    )

    private data class LoadedRecModel(
        val id: String,
        val langTag: String,
        val session: OrtSession,
        val inputName: String,
        val channels: Int,
        val targetHeight: Int,
        val rawDict: List<String>,
    ) : Closeable {
        override fun close() {
            try {
                session.close()
            } catch (_: Throwable) {
            }
        }
    }

    private val lock = Any()
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var detSessionId: String? = null
    private var detSession: OrtSession? = null
    private var detInputName: String = "x"
    private val recCache = LinkedHashMap<String, LoadedRecModel>(4, 0.75f, true)

    fun isModelFileValid(file: File, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (expectedSha256.isBlank()) return true
        return sha256Hex(file).equals(expectedSha256.trim(), ignoreCase = true)
    }

    fun recognizeArgb(
        argb: IntArray,
        width: Int,
        height: Int,
        detModelFile: File,
        recSpecs: List<Pair<OcrModelCatalog.ModelEntry, File>>,
        directCropIfEmpty: Boolean = true,
    ): OcrResult {
        if (width <= 0 || height <= 0 || argb.size < width * height || recSpecs.isEmpty()) {
            return OcrResult("", emptyList(), 0L, 0L, emptyList())
        }

        val tDetStart = System.nanoTime()
        val detTensor = OcrPostProcessor.prepareDetTensor(argb, width, height)
        val boxes = runDet(detModelFile, detTensor).let { detected ->
            if (detected.isEmpty() && directCropIfEmpty && maxOf(width, height) <= 480) {
                listOf(OcrPostProcessor.TextBox(0, 0, width, height, 1.0f))
            } else {
                detected
            }
        }
        val detMs = (System.nanoTime() - tDetStart) / 1_000_000L
        if (boxes.isEmpty()) {
            return OcrResult("", emptyList(), detMs, 0L, emptyList())
        }

        val tRecStart = System.nanoTime()
        val loadedRecs = recSpecs.map { (entry, file) ->
            getOrLoadRecModel(entry, file)
        }

        val bestPerBox = ArrayList<LineResult>(boxes.size)
        for (box in boxes) {
            var bestText = ""
            var bestConf = -1f
            var bestLang = loadedRecs.first().langTag
            for (rec in loadedRecs) {
                val decoded = runRecOnBox(rec, argb, width, height, box)
                if (decoded.text.isNotBlank() && decoded.confidence > bestConf) {
                    bestConf = decoded.confidence
                    bestText = adjustLogicalOrder(decoded.text, rec.langTag)
                    bestLang = rec.langTag
                }
            }
            if (bestText.isNotBlank()) {
                bestPerBox.add(LineResult(bestText, bestConf.coerceAtLeast(0f), box, bestLang))
            }
        }
        val recMs = (System.nanoTime() - tRecStart) / 1_000_000L
        val joined = bestPerBox.joinToString("\n") { it.text }
        return OcrResult(
            text = joined,
            lines = bestPerBox,
            detMs = detMs,
            recMs = recMs,
            modelsUsed = loadedRecs.map { it.id },
        )
    }

    private fun runDet(detModelFile: File, detTensor: OcrPostProcessor.DetTensor): List<OcrPostProcessor.TextBox> {
        val (session, inputName) = getOrLoadDetModel(detModelFile)
        val shape = longArrayOf(1L, 3L, detTensor.detHeight.toLong(), detTensor.detWidth.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(detTensor.data), shape).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { result ->
                val outTensor = result[0] as? OnnxTensor ?: return emptyList()
                val outShape = outTensor.info.shape
                val mapH = outShape.getOrNull(outShape.size - 2)?.toInt() ?: detTensor.detHeight
                val mapW = outShape.getOrNull(outShape.size - 1)?.toInt() ?: detTensor.detWidth
                if (mapW != detTensor.detWidth || mapH != detTensor.detHeight) {
                    return emptyList()
                }
                val fb = outTensor.floatBuffer
                val probMap = FloatArray(fb.remaining())
                fb.get(probMap)
                return OcrPostProcessor.extractTextBoxes(probMap, detTensor)
            }
        }
    }

    private fun runRecOnBox(
        rec: LoadedRecModel,
        argb: IntArray,
        width: Int,
        height: Int,
        box: OcrPostProcessor.TextBox,
    ): OcrPostProcessor.DecodedLine {
        val recTensor = OcrPostProcessor.prepareRecTensor(
            argb = argb,
            srcWidth = width,
            srcHeight = height,
            box = box,
            channels = rec.channels,
            targetHeight = rec.targetHeight,
        )
        val shape = longArrayOf(1L, rec.channels.toLong(), rec.targetHeight.toLong(), recTensor.batchWidth.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(recTensor.data), shape).use { inputTensor ->
            rec.session.run(mapOf(rec.inputName to inputTensor)).use { result ->
                val outTensor = result[0] as? OnnxTensor ?: return OcrPostProcessor.DecodedLine("", 0f)
                val outShape = outTensor.info.shape
                if (outShape.size < 3) return OcrPostProcessor.DecodedLine("", 0f)
                val timeSteps = outShape[outShape.size - 2].toInt()
                val numClasses = outShape[outShape.size - 1].toInt()
                val fb = outTensor.floatBuffer
                val logits = FloatArray(fb.remaining())
                fb.get(logits)
                val charTable = OcrPostProcessor.buildCharacterTable(rec.rawDict, numClasses)
                return OcrPostProcessor.decodeCtc(logits, timeSteps, numClasses, charTable)
            }
        }
    }

    private fun adjustLogicalOrder(rawText: String, langTag: String): String {
        if (langTag in RTL_MODEL_LANGS || OcrPostProcessor.visualToLogicalIfRtl(rawText) != rawText) {
            return OcrPostProcessor.visualToLogicalIfRtl(rawText)
        }
        return rawText
    }

    private fun getOrLoadDetModel(file: File): Pair<OrtSession, String> = synchronized(lock) {
        val key = file.absolutePath
        val existing = detSession
        if (existing != null && detSessionId == key) {
            return existing to detInputName
        }
        existing?.close()
        val session = createSession(file)
        val inputName = session.inputNames.firstOrNull() ?: "x"
        detSession = session
        detSessionId = key
        detInputName = inputName
        return session to inputName
    }

    private fun getOrLoadRecModel(
        entry: OcrModelCatalog.ModelEntry,
        modelFile: File,
    ): LoadedRecModel = synchronized(lock) {
        val key = modelFile.absolutePath
        recCache[key]?.let { return it }
        if (recCache.size >= MAX_CACHED_REC_MODELS) {
            val eldestKey = recCache.keys.firstOrNull()
            eldestKey?.let { recCache.remove(it)?.close() }
        }
        val session = createSession(modelFile)
        val inputName = session.inputNames.firstOrNull() ?: "x"
        val tensorInfo = session.inputInfo[inputName]?.info as? TensorInfo
        val shape = tensorInfo?.shape
        val channels = shape?.getOrNull(1)?.toInt()?.takeIf { it == 1 || it == 3 } ?: 3
        val targetHeight = shape?.getOrNull(2)?.toInt()?.takeIf { it in 24..96 } ?: 48
        val rawDict = loadCharacterLines(session, modelFile)
        val loaded = LoadedRecModel(
            id = entry.id,
            langTag = entry.langTag,
            session = session,
            inputName = inputName,
            channels = channels,
            targetHeight = targetHeight,
            rawDict = rawDict,
        )
        recCache[key] = loaded
        return loaded
    }

    private fun loadCharacterLines(session: OrtSession, modelFile: File): List<String> {
        val embedded = try {
            session.metadata.customMetadata["character"]
        } catch (_: Throwable) {
            null
        }
        if (!embedded.isNullOrEmpty()) {
            return embedded.split('\n').map { it.trimEnd('\r') }
        }
        val siblingDict = File(modelFile.parentFile, "dict.txt")
        if (siblingDict.isFile) {
            return siblingDict.readLines(Charsets.UTF_8).map { it.trimEnd('\r', '\n') }
        }
        val namedDict = File(modelsDir, "${modelFile.nameWithoutExtension}.dict.txt")
        if (namedDict.isFile) {
            return namedDict.readLines(Charsets.UTF_8).map { it.trimEnd('\r', '\n') }
        }
        return emptyList()
    }

    private fun createSession(modelFile: File): OrtSession {
        val opts = OrtSession.SessionOptions()
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        opts.setIntraOpNumThreads(threads)
        opts.setInterOpNumThreads(1)
        if (preferNnapi) {
            try {
                opts.addNnapi()
            } catch (_: Throwable) {
                // Non-Android JVM or devices without NNAPI fall back cleanly to CPU/XNNPACK.
            }
        }
        return try {
            env.createSession(modelFile.absolutePath, opts)
        } finally {
            try {
                opts.close()
            } catch (_: Throwable) {
            }
        }
    }

    override fun close() = synchronized(lock) {
        try {
            detSession?.close()
        } catch (_: Throwable) {
        }
        detSession = null
        detSessionId = null
        recCache.values.forEach { it.close() }
        recCache.clear()
    }

    companion object {
        private const val MAX_CACHED_REC_MODELS = 3
        private val RTL_MODEL_LANGS = setOf("arabic", "ar", "fa", "ur", "he")

        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
