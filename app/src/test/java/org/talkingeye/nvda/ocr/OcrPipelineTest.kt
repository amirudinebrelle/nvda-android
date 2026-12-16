package org.talkingeye.nvda.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale

class OcrPipelineTest {

    @Test
    fun parsesRapidOcrCatalogDynamicallyWithoutHardcodingLanguages() {
        val sampleYaml = """
            onnxruntime:
              PP-OCRv5:
                det:
                  ch_PP-OCRv5_det_mobile:
                    model_dir: https://example.com/ch_PP-OCRv5_det_mobile.onnx
                    SHA256: abc
                rec:
                  en_PP-OCRv5_rec_mobile:
                    model_dir: https://example.com/en_PP-OCRv5_rec_mobile.onnx
                    SHA256: def
                  arabic_PP-OCRv5_rec_mobile:
                    model_dir: https://example.com/arabic_PP-OCRv5_rec_mobile.onnx
                    SHA256: ghi
                  cyrillic_PP-OCRv5_rec_mobile:
                    model_dir: https://example.com/cyrillic_PP-OCRv5_rec_mobile.onnx
                    SHA256: jkl
                  devanagari_PP-OCRv5_rec_mobile:
                    model_dir: https://example.com/devanagari_PP-OCRv5_rec_mobile.onnx
                    SHA256: mno
              PP-OCRv6:
                det:
                  multi_PP-OCRv6_det_tiny:
                    model_dir: https://example.com/PP-OCRv6_det_tiny.onnx
                    SHA256: v6d
                rec:
                  multi_PP-OCRv6_rec_tiny:
                    model_dir: https://example.com/PP-OCRv6_rec_tiny.onnx
                    SHA256: v6r
        """.trimIndent()

        val entries = OcrModelCatalog.parseCatalogYaml(sampleYaml)
        assertEquals(7, entries.size)

        val arSelection = OcrModelCatalog.resolveSelection(entries, "auto", Locale.forLanguageTag("ar"))
        assertEquals("multi_PP-OCRv6_det_tiny", arSelection.detModel?.id)
        assertEquals(listOf("arabic_PP-OCRv5_rec_mobile", "multi_PP-OCRv6_rec_tiny"), arSelection.recModels.map { it.id })

        val ruSelection = OcrModelCatalog.resolveSelection(entries, "cyrillic", Locale.ENGLISH)
        assertEquals(listOf("cyrillic_PP-OCRv5_rec_mobile"), ruSelection.recModels.map { it.id })

        val hiSelection = OcrModelCatalog.resolveSelection(entries, "hi", Locale.ENGLISH)
        assertEquals(listOf("devanagari_PP-OCRv5_rec_mobile"), hiSelection.recModels.map { it.id })
    }

    @Test
    fun detPreprocessExtractAndCtcDecodeWorkCorrectly() {
        val w = 160
        val h = 48
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val detTensor = OcrPostProcessor.prepareDetTensor(pixels, w, h, maxSideLen = 960)
        assertEquals(160, detTensor.detWidth)
        assertEquals(64, detTensor.detHeight)
        assertEquals(3 * 160 * 64, detTensor.data.size)

        val probMap = FloatArray(detTensor.detWidth * detTensor.detHeight) { 0.01f }
        for (y in 12 until 36) {
            for (x in 20 until 120) {
                probMap[y * detTensor.detWidth + x] = 0.92f
            }
        }
        val boxes = OcrPostProcessor.extractTextBoxes(probMap, detTensor)
        assertEquals(1, boxes.size)
        val box = boxes.first()
        assertTrue("Expected box within 15..140, got $box", box.left <= 20 && box.right >= 120)

        val dict = OcrPostProcessor.buildCharacterTable(listOf("a", "b", "c"), numClasses = 5)
        assertEquals(listOf("blank", "a", "b", "c", " "), dict)

        // Timesteps: 'a'(1), 'a'(1), blank(0), 'b'(2), 'c'(3) -> "abc"
        val logits = FloatArray(5 * 5) { 0f }
        fun setLogit(t: Int, c: Int, v: Float) {
            logits[t * 5 + c] = v
        }
        setLogit(0, 1, 0.9f)
        setLogit(1, 1, 0.9f)
        setLogit(2, 0, 0.9f)
        setLogit(3, 2, 0.9f)
        setLogit(4, 3, 0.95f)
        val decoded = OcrPostProcessor.decodeCtc(logits, timeSteps = 5, numClasses = 5, charTable = dict)
        assertEquals("abc", decoded.text)
    }

    @Test
    fun realOnnxInferenceTestIfCachedModelsPresent() {
        val modelDir = File("/tmp/nvda_ocr_test_models")
        val detFile = File(modelDir, "PP-OCRv6_det_tiny.onnx")
        val multiRecFile = File(modelDir, "PP-OCRv6_rec_tiny.onnx")
        val arRecFile = File(modelDir, "arabic_PP-OCRv5_rec_mobile.onnx")
        if (!detFile.isFile || !multiRecFile.isFile || !arRecFile.isFile) {
            // Skip network downloads inside offline unit-test runs when fixture cache is absent.
            return
        }

        val img = BufferedImage(640, 180, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, img.width, img.height)
        g.color = Color.BLACK
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 34)
        g.drawString("Talking Eye 2026", 36, 70)
        g.drawString("Wi-Fi Settings", 36, 130)
        g.dispose()

        val argb = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        val engine = OcrEngine(modelDir, preferNnapi = false)
        engine.use {
            val entryMulti = OcrModelCatalog.ModelEntry(
                id = "multi_PP-OCRv6_rec_tiny",
                version = "PP-OCRv6",
                task = "rec",
                url = multiRecFile.toURI().toString(),
                sha256 = "",
                langTag = "multi",
                displayName = "Multi",
            )
            val result = it.recognizeArgb(argb, img.width, img.height, detFile, listOf(entryMulti to multiRecFile))
            println("REAL_ONNX_EN: detMs=${result.detMs} recMs=${result.recMs} text=${result.text.replace('\n', '|')}")
            assertNotNull(result.text)
            assertTrue("Expected 'Talking' or 'Eye' in '${result.text}'", result.text.contains("Talking", ignoreCase = true) || result.text.contains("Eye", ignoreCase = true))
            assertTrue("Expected 'Wi-Fi' or 'Settings' in '${result.text}'", result.text.contains("Settings", ignoreCase = true))

            // Render real Arabic text PNG too and verify Arabic recognition via PP-OCRv5 Arabic model.
            val arImg = BufferedImage(480, 120, BufferedImage.TYPE_INT_ARGB)
            val ag = arImg.createGraphics()
            ag.color = Color.WHITE
            ag.fillRect(0, 0, arImg.width, arImg.height)
            ag.color = Color.BLACK
            ag.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            ag.font = Font(Font.SANS_SERIF, Font.PLAIN, 36)
            ag.drawString("مرحبا", 160, 72)
            ag.dispose()
            val arArgb = arImg.getRGB(0, 0, arImg.width, arImg.height, null, 0, arImg.width)
            val entryAr = OcrModelCatalog.ModelEntry(
                id = "arabic_PP-OCRv5_rec_mobile",
                version = "PP-OCRv5",
                task = "rec",
                url = arRecFile.toURI().toString(),
                sha256 = "",
                langTag = "arabic",
                displayName = "Arabic",
            )
            val arRes = it.recognizeArgb(arArgb, arImg.width, arImg.height, detFile, listOf(entryAr to arRecFile))
            println("REAL_ONNX_AR: detMs=${arRes.detMs} recMs=${arRes.recMs} text=${arRes.text.replace('\n', '|')}")
            assertTrue("Expected Arabic letters in '${arRes.text}'", arRes.text.any { ch -> ch in '\u0600'..'\u06FF' })

            // Warm dual-model multi-script test (Arabic + English + numbers together).
            val mixedImg = BufferedImage(640, 200, BufferedImage.TYPE_INT_ARGB)
            val mg = mixedImg.createGraphics()
            mg.color = Color.WHITE
            mg.fillRect(0, 0, mixedImg.width, mixedImg.height)
            mg.color = Color.BLACK
            mg.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            mg.font = Font(Font.SANS_SERIF, Font.BOLD, 34)
            mg.drawString("مرحبا", 36, 65)
            mg.drawString("Talking Eye 2026", 36, 120)
            mg.drawString("Tetapan Sistem", 36, 175)
            mg.dispose()
            val mixedArgb = mixedImg.getRGB(0, 0, mixedImg.width, mixedImg.height, null, 0, mixedImg.width)
            val mixedRes = it.recognizeArgb(
                mixedArgb,
                mixedImg.width,
                mixedImg.height,
                detFile,
                listOf(entryMulti to multiRecFile, entryAr to arRecFile),
            )
            println("REAL_ONNX_MIXED_WARM: detMs=${mixedRes.detMs} recMs=${mixedRes.recMs} text=${mixedRes.text.replace('\n', '|')}")
            assertTrue("Expected Arabic in '${mixedRes.text}'", mixedRes.text.any { ch -> ch in '\u0600'..'\u06FF' })
            assertTrue("Expected Talking Eye in '${mixedRes.text}'", mixedRes.text.contains("Talking", ignoreCase = true))
            assertTrue("Expected Tetapan in '${mixedRes.text}'", mixedRes.text.contains("Tetapan", ignoreCase = true))
        }
    }
}
