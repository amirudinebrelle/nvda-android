package org.talkingeye.nvda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LogicalGranularityTest {

    @Test
    fun mixedArabicRtlAndEnglishLtrStepsInExactLogicalWordOrder() {
        val stepper = LogicalGranularityStepper()
        val text = "افتح تطبيق be my eyes الآن"

        val forwardWords = ArrayList<String>()
        while (true) {
            val span = stepper.step("node-1", text, "words", forward = true, locale = Locale.forLanguageTag("ar"))
                ?: break
            forwardWords.add(span.text)
        }
        assertEquals(listOf("افتح", "تطبيق", "be", "my", "eyes", "الآن"), forwardWords)

        // Stepping backward from the end must walk back through eyes -> my -> be cleanly.
        assertEquals("eyes", stepper.step("node-1", text, "words", forward = false, locale = Locale.forLanguageTag("ar"))?.text)
        assertEquals("my", stepper.step("node-1", text, "words", forward = false, locale = Locale.forLanguageTag("ar"))?.text)
        assertEquals("be", stepper.step("node-1", text, "words", forward = false, locale = Locale.forLanguageTag("ar"))?.text)
        assertEquals("تطبيق", stepper.step("node-1", text, "words", forward = false, locale = Locale.forLanguageTag("ar"))?.text)
        assertEquals("افتح", stepper.step("node-1", text, "words", forward = false, locale = Locale.forLanguageTag("ar"))?.text)
        assertNull(stepper.step("node-1", text, "words", forward = false, locale = Locale.forLanguageTag("ar")))
    }

    @Test
    fun embeddedEnglishOnlyPhraseStartsAtFirstWordNeverLastWord() {
        val stepper = LogicalGranularityStepper()
        val rtlLocale = Locale.forLanguageTag("ar")
        val text = "be my eyes"
        assertEquals("be", stepper.step("k1", text, "words", forward = true, locale = rtlLocale)?.text)
        assertEquals("my", stepper.step("k1", text, "words", forward = true, locale = rtlLocale)?.text)
        assertEquals("eyes", stepper.step("k1", text, "words", forward = true, locale = rtlLocale)?.text)
        assertNull(stepper.step("k1", text, "words", forward = true, locale = rtlLocale))
    }

    @Test
    fun characterLineAndParagraphGranularityWorkAcrossScripts() {
        val stepper = LogicalGranularityStepper()
        val text = "Hello\nمرحبا 2026\n\n日本語テスト"

        val lines = LogicalGranularityStepper.extractSpans(text, "lines", Locale.ENGLISH).map { it.text }
        assertEquals(listOf("Hello", "مرحبا 2026", "日本語テスト"), lines)

        val paragraphs = LogicalGranularityStepper.extractSpans(text, "paragraphs", Locale.ENGLISH).map { it.text }
        assertEquals(listOf("Hello", "مرحبا 2026", "日本語テスト"), paragraphs)

        val firstChar = stepper.step("k2", "السلام", "characters", forward = true, locale = Locale.forLanguageTag("ar"))
        val secondChar = stepper.step("k2", "السلام", "characters", forward = true, locale = Locale.forLanguageTag("ar"))
        assertEquals("ا", firstChar?.text)
        assertEquals("ل", secondChar?.text)
    }

    @Test
    fun webViewAndRoleStateHelpersBehaveConsistently() {
        assertTrue(NodeTextHelper.isWebViewClassName("android.webkit.WebView"))
        assertTrue(NodeTextHelper.isWebViewClassName("org.mozilla.geckoview.GeckoView"))
        assertTrue(NodeTextHelper.isOnlyRoleOrState("switch", "switch", listOf("checked", "not checked")))
        assertTrue(NodeTextHelper.isOnlyRoleOrState("غير محدد", "مفتاح تبديل", listOf("محدد", "غير محدد")))
    }
}
