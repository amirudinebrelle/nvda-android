package org.talkingeye.nvda.ocr

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Dynamic, zero-hardcode OCR model catalog backed by RapidOCR's upstream model manifest
 * (`default_models.yaml`) plus local on-disk model discovery.
 *
 * Adding any new script/language upstream or dropping a `.onnx` model into `<filesDir>/ocr_models`
 * exposes it immediately without changing app code.
 */
internal object OcrModelCatalog {

    const val CATALOG_URL =
        "https://raw.githubusercontent.com/RapidAI/RapidOCR/main/python/rapidocr/default_models.yaml"
    const val CATALOG_CACHE_NAME = "ocr_catalog.yaml"
    const val MODELS_DIR_NAME = "ocr_models"

    data class ModelEntry(
        val id: String,
        val version: String,
        val task: String, // "det", "rec", "cls"
        val url: String,
        val sha256: String,
        val langTag: String,
        val displayName: String,
    )

    data class LanguageChoice(
        val id: String, // "auto", "multi", or specific language/model tag from catalog
        val displayName: String,
        val installed: Boolean,
    )

    data class CatalogSelection(
        val detModel: ModelEntry?,
        val recModels: List<ModelEntry>,
    )

    /**
     * Parses `onnxruntime:` entries from RapidOCR's `default_models.yaml` cleanly without external YAML deps.
     */
    fun parseCatalogYaml(yamlText: String): List<ModelEntry> {
        val entries = ArrayList<ModelEntry>()
        val lines = yamlText.lines()
        var inOnnxRuntime = false
        var currentVersion = ""
        var currentTask = ""
        var currentKey = ""
        var currentUrl = ""
        var currentSha = ""

        fun flushCurrent() {
            if (inOnnxRuntime && currentKey.isNotEmpty() && currentUrl.isNotEmpty() &&
                currentTask in setOf("det", "rec", "cls")
            ) {
                val langTag = inferLangTagFromKey(currentKey, currentTask)
                entries.add(
                    ModelEntry(
                        id = currentKey,
                        version = currentVersion,
                        task = currentTask,
                        url = currentUrl,
                        sha256 = currentSha,
                        langTag = langTag,
                        displayName = buildDisplayName(currentKey, langTag, currentVersion),
                    ),
                )
            }
            currentKey = ""
            currentUrl = ""
            currentSha = ""
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val indent = rawLine.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }

            if (indent == 0) {
                flushCurrent()
                inOnnxRuntime = trimmed == "onnxruntime:"
                currentVersion = ""
                currentTask = ""
                continue
            }
            if (!inOnnxRuntime) continue

            if (indent == 2 && trimmed.endsWith(":")) {
                flushCurrent()
                currentVersion = trimmed.removeSuffix(":")
                currentTask = ""
            } else if (indent == 4 && trimmed.endsWith(":")) {
                flushCurrent()
                currentTask = trimmed.removeSuffix(":")
            } else if (indent == 6 && trimmed.endsWith(":")) {
                flushCurrent()
                currentKey = trimmed.removeSuffix(":")
            } else if (indent >= 8 && currentKey.isNotEmpty()) {
                when {
                    trimmed.startsWith("model_dir:") ->
                        currentUrl = trimmed.removePrefix("model_dir:").trim().trim('"', '\'')
                    trimmed.startsWith("SHA256:") ->
                        currentSha = trimmed.removePrefix("SHA256:").trim().trim('"', '\'')
                }
            }
        }
        flushCurrent()
        return entries
    }

    private fun inferLangTagFromKey(key: String, task: String): String {
        if (task != "rec") return key
        val prefix = key.substringBefore("_PP-OCR").substringBefore("_ppocr").lowercase(Locale.ROOT)
        return when (prefix) {
            "ch" -> "zh"
            "multi" -> "multi"
            "en" -> "en"
            "th" -> "th"
            "el" -> "el"
            "ta" -> "ta"
            "te" -> "te"
            else -> prefix
        }
    }

    private fun buildDisplayName(key: String, langTag: String, version: String): String {
        if (langTag == "multi") return "Multilingual ($version — $key)"
        val localeName = Locale.forLanguageTag(
            when (langTag) {
                "arabic" -> "ar"
                "korean" -> "ko"
                "latin" -> "fr"
                "eslav", "cyrillic" -> "ru"
                "devanagari" -> "hi"
                else -> langTag
            },
        ).getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() && it != langTag }
        val base = when (langTag) {
            "latin" -> "Latin scripts (32+ languages)"
            "cyrillic" -> "Cyrillic scripts"
            "eslav" -> "East Slavic (Cyrillic)"
            "devanagari" -> "Devanagari (Hindi/Marathi/Nepali)"
            "arabic" -> "Arabic script (Arabic/Urdu/Persian)"
            else -> localeName ?: langTag
        }
        return "$base ($version)"
    }

    /**
     * Lists installed `.onnx` models directly inside [modelsDir] for offline discovery even with no YAML cache.
     */
    fun scanLocalModels(modelsDir: File): List<ModelEntry> {
        if (!modelsDir.isDirectory) return emptyList()
        val found = ArrayList<ModelEntry>()
        modelsDir.listFiles()?.forEach { entry ->
            if (entry.isFile && entry.name.endsWith(".onnx", ignoreCase = true)) {
                val id = entry.nameWithoutExtension
                val task = when {
                    id.contains("_det") -> "det"
                    id.contains("_cls") -> "cls"
                    else -> "rec"
                }
                val lang = inferLangTagFromKey(id, task)
                found.add(
                    ModelEntry(
                        id = id,
                        version = "local",
                        task = task,
                        url = entry.toURI().toString(),
                        sha256 = "",
                        langTag = lang,
                        displayName = buildDisplayName(id, lang, "local"),
                    ),
                )
            } else if (entry.isDirectory) {
                val rec = File(entry, "rec.onnx")
                if (rec.isFile) {
                    val lang = entry.name.lowercase(Locale.ROOT)
                    found.add(
                        ModelEntry(
                            id = "${lang}_local_rec",
                            version = "local",
                            task = "rec",
                            url = rec.toURI().toString(),
                            sha256 = "",
                            langTag = lang,
                            displayName = buildDisplayName(entry.name, lang, "local"),
                        ),
                    )
                }
            }
        }
        return found
    }

    /**
     * Merges cached/fetched remote catalog with local files, and picks the fastest lightweight
     * detector + matching recognition model(s) dynamically based on [requestedLanguage] and device [locale].
     */
    fun resolveSelection(
        entries: List<ModelEntry>,
        requestedLanguage: String,
        locale: Locale = Locale.getDefault(),
        downloadedIds: Set<String> = emptySet(),
    ): CatalogSelection {
        val detCandidates = entries.filter { it.task == "det" }
        val recCandidates = entries.filter { it.task == "rec" }

        val bestDet = pickLightestDet(detCandidates, downloadedIds)
        val req = requestedLanguage.trim().lowercase(Locale.ROOT)

        if (req.isNotEmpty() && req != "auto") {
            val directMatches = recCandidates.filter { entry ->
                entry.id.equals(requestedLanguage, ignoreCase = true) ||
                    entry.langTag.equals(req, ignoreCase = true) ||
                    matchesLocaleAlias(req, entry.langTag)
            }.sortedByDescending { preferenceScore(it, downloadedIds) }
            if (directMatches.isNotEmpty()) {
                return CatalogSelection(bestDet, listOf(directMatches.first()))
            }
        }

        // Auto mode: prioritize already-downloaded recognition models + device system locale + lightweight multi.
        val selected = LinkedHashMap<String, ModelEntry>()
        val sysLang = locale.language.lowercase(Locale.ROOT)
        val sysRec = recCandidates.filter { entry ->
            entry.langTag.equals(sysLang, ignoreCase = true) || matchesLocaleAlias(sysLang, entry.langTag)
        }.maxByOrNull { preferenceScore(it, downloadedIds) }
        if (sysRec != null) {
            selected[sysRec.id] = sysRec
        }

        val multiRec = recCandidates.filter { it.langTag == "multi" }
            .maxByOrNull { preferenceScore(it, downloadedIds) }
        if (multiRec != null && selected.size < 2) {
            selected[multiRec.id] = multiRec
        }

        // Include any additional user-downloaded scripts (e.g. Arabic + Multilingual) up to 3 active packs.
        for (entry in recCandidates) {
            if (selected.size >= 3) break
            if (entry.id in downloadedIds && !selected.containsKey(entry.id)) {
                selected[entry.id] = entry
            }
        }
        return CatalogSelection(bestDet, selected.values.toList())
    }

    private fun pickLightestDet(detCandidates: List<ModelEntry>, downloadedIds: Set<String>): ModelEntry? {
        return detCandidates.maxByOrNull { entry ->
            var score = 0
            if (entry.id in downloadedIds) score += 100
            when {
                entry.id.contains("_tiny") -> score += 50
                entry.id.contains("_mobile") -> score += 40
                entry.id.contains("_small") -> score += 30
                entry.id.contains("_server") -> score -= 50
            }
            when (entry.version) {
                "PP-OCRv6" -> score += 20
                "PP-OCRv5" -> score += 15
                "PP-OCRv4" -> score += 10
            }
            score
        }
    }

    private fun preferenceScore(entry: ModelEntry, downloadedIds: Set<String>): Int {
        var score = 0
        if (entry.id in downloadedIds) score += 100
        when {
            entry.id.contains("_tiny") -> score += 45
            entry.id.contains("_mobile") -> score += 40
            entry.id.contains("_small") -> score += 25
            entry.id.contains("_server") -> score -= 40
        }
        when (entry.version) {
            "PP-OCRv6" -> score += 20
            "PP-OCRv5" -> score += 15
            "PP-OCRv4" -> score += 10
        }
        return score
    }

    private fun matchesLocaleAlias(lang: String, entryLangTag: String): Boolean {
        val norm = lang.lowercase(Locale.ROOT)
        return when (entryLangTag) {
            "arabic" -> norm in setOf("ar", "ur", "fa", "arabic")
            "latin" -> norm in setOf(
                "ms", "id", "fr", "de", "es", "it", "pt", "nl", "pl", "tr", "vi", "tl", "sw",
                "cs", "da", "fi", "hr", "hu", "is", "lt", "lv", "no", "ro", "sk", "sl", "sv",
                "latin",
            )
            "cyrillic", "eslav" -> norm in setOf("ru", "uk", "be", "bg", "sr", "kk", "cyrillic", "eslav")
            "devanagari" -> norm in setOf("hi", "mr", "ne", "sa", "devanagari")
            "zh" -> norm in setOf("zh", "ch", "ja", "jp", "chinese_cht")
            "korean" -> norm in setOf("ko", "korean")
            else -> norm == entryLangTag
        }
    }

    fun refreshCatalogFromNetwork(cacheFile: File, timeoutMs: Int = 6000): List<ModelEntry> {
        val conn = (URL(CATALOG_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "TalkingEye-NVDA-Android")
        }
        return conn.useInput { body ->
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(body)
            tmp.renameTo(cacheFile)
            parseCatalogYaml(body)
        }
    }

    fun loadCachedOrEmpty(cacheFile: File, modelsDir: File): List<ModelEntry> {
        val local = scanLocalModels(modelsDir)
        val fromCache = if (cacheFile.isFile) {
            try {
                parseCatalogYaml(cacheFile.readText())
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }
        if (fromCache.isEmpty()) return local
        val byId = LinkedHashMap<String, ModelEntry>()
        local.forEach { byId[it.id] = it }
        fromCache.forEach { if (!byId.containsKey(it.id)) byId[it.id] = it }
        return byId.values.toList()
    }

    private inline fun <T> HttpURLConnection.useInput(block: (String) -> T): T {
        try {
            if (responseCode !in 200..299) {
                throw IllegalStateException("HTTP $responseCode fetching OCR catalog")
            }
            return inputStream.bufferedReader().use { block(it.readText()) }
        } finally {
            disconnect()
        }
    }
}
