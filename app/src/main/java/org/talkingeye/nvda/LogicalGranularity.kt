package org.talkingeye.nvda

import java.text.BreakIterator
import java.util.Locale

/**
 * Pure logical-order text granularity stepper modelled after TalkBack's
 * GranularityTraversal + GranularityIterator.
 *
 * Unlike Android framework's ACTION_NEXT_AT_MOVEMENT_GRANULARITY on static
 * views (which traverses RTL + embedded LTR text in visual BiDi order and races
 * with selection events), stepping with ICU/Java BreakIterator over UTF-16
 * logical offsets walks words, characters, sentences, lines, and paragraphs in
 * exact reading sequence across any script or mixed RTL/LTR string.
 */
internal class LogicalGranularityStepper {

    enum class Direction { FORWARD, BACKWARD }

    data class Span(val start: Int, val end: Int, val text: String)

    private var currentKey: String = ""
    private var currentText: String = ""
    private var currentUnit: String = ""
    private var cursorOffset: Int = 0
    private var hasCursor: Boolean = false
    private var lastSpanStart: Int = -1
    private var lastSpanEnd: Int = -1

    fun reset() {
        currentKey = ""
        currentText = ""
        currentUnit = ""
        cursorOffset = 0
        hasCursor = false
        lastSpanStart = -1
        lastSpanEnd = -1
    }

    /**
     * Step within [text] for the node identified by [nodeKey] along [unit].
     * Returns the next logical [Span], or `null` when reaching the start/end boundary.
     */
    fun step(
        nodeKey: String,
        text: String,
        unit: String,
        forward: Boolean,
        locale: Locale = Locale.getDefault(),
    ): Span? {
        if (text.isEmpty()) return null

        val sameTarget = hasCursor && currentKey == nodeKey && currentText == text
        if (!sameTarget) {
            currentKey = nodeKey
            currentText = text
            currentUnit = unit
            hasCursor = true
            cursorOffset = if (forward) 0 else text.length
            lastSpanStart = -1
            lastSpanEnd = -1
        } else if (currentUnit != unit) {
            // Re-anchor at start of last spoken span when switching granularity unit (e.g. words -> characters).
            if (lastSpanStart >= 0) cursorOffset = lastSpanStart
            currentUnit = unit
            lastSpanStart = -1
            lastSpanEnd = -1
        }

        val spans = extractSpans(text, unit, locale)
        if (spans.isEmpty()) return null

        val chosen = if (forward) {
            spans.firstOrNull { span ->
                val isLast = span.start == lastSpanStart && span.end == lastSpanEnd
                !isLast && (span.start >= cursorOffset || span.end > cursorOffset)
            }
        } else {
            spans.lastOrNull { span ->
                val isLast = span.start == lastSpanStart && span.end == lastSpanEnd
                !isLast && (span.end <= cursorOffset || span.start < cursorOffset)
            }
        } ?: return null

        cursorOffset = if (forward) chosen.end else chosen.start
        lastSpanStart = chosen.start
        lastSpanEnd = chosen.end
        return chosen
    }

    companion object {

        fun extractSpans(
            text: String,
            unit: String,
            locale: Locale = Locale.getDefault(),
        ): List<Span> = when (unit) {
            "characters", "character" -> breakSpans(text, BreakIterator.getCharacterInstance(locale), skipWhitespaceOnly = false)
            "words", "word" -> wordSpans(text, locale)
            "sentences", "sentence" -> breakSpans(text, BreakIterator.getSentenceInstance(locale), skipWhitespaceOnly = true)
            "lines", "line" -> newlineSpans(text, blankLineSeparated = false)
            "paragraphs", "paragraph" -> newlineSpans(text, blankLineSeparated = true)
            else -> newlineSpans(text, blankLineSeparated = false)
        }

        private fun breakSpans(
            text: String,
            iterator: BreakIterator,
            skipWhitespaceOnly: Boolean,
        ): List<Span> {
            iterator.setText(text)
            val result = ArrayList<Span>()
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                if (end > start) {
                    val piece = text.substring(start, end)
                    if (!skipWhitespaceOnly || piece.isNotBlank()) {
                        result.add(Span(start, end, piece))
                    }
                }
                start = end
                end = iterator.next()
            }
            return result
        }

        private fun wordSpans(text: String, locale: Locale): List<Span> {
            val iterator = BreakIterator.getWordInstance(locale)
            iterator.setText(text)
            val words = ArrayList<Span>()
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                if (end > start) {
                    val piece = text.substring(start, end)
                    if (isWordToken(piece)) {
                        words.add(Span(start, end, piece))
                    }
                }
                start = end
                end = iterator.next()
            }
            if (words.isNotEmpty()) return words
            // Fallback for punctuation-only controls so users can still inspect symbols by word.
            return breakSpans(text, BreakIterator.getWordInstance(locale), skipWhitespaceOnly = true)
        }

        private fun isWordToken(piece: String): Boolean {
            if (piece.isBlank()) return false
            var index = 0
            while (index < piece.length) {
                val cp = piece.codePointAt(index)
                if (Character.isLetterOrDigit(cp)) return true
                index += Character.charCount(cp)
            }
            return false
        }

        private fun newlineSpans(text: String, blankLineSeparated: Boolean): List<Span> {
            val result = ArrayList<Span>()
            val regex = if (blankLineSeparated) {
                Regex("(?:\\r?\\n){2,}|\\r?\\n")
            } else {
                Regex("\\r?\\n")
            }
            var pos = 0
            for (match in regex.findAll(text)) {
                if (match.range.first > pos) {
                    val slice = text.substring(pos, match.range.first)
                    if (slice.isNotBlank()) {
                        result.add(Span(pos, match.range.first, slice.trim()))
                    }
                }
                pos = match.range.last + 1
            }
            if (pos < text.length) {
                val tail = text.substring(pos)
                if (tail.isNotBlank()) {
                    result.add(Span(pos, text.length, tail.trim()))
                }
            }
            return result
        }
    }
}
