package org.talkingeye.nvda

class TypingTracker {

    class Change(
        val inserted: String,
        val deleted: String,
        val completedWord: String?
    ) {

        val isEmpty: Boolean
            get() = inserted.isEmpty() && deleted.isEmpty()

        val isSingleCharacter: Boolean
            get() = inserted.isNotEmpty() && inserted.codePointCount(0, inserted.length) == 1
    }

    private var lastKey: String? = null
    private var lastText: String = ""

    fun update(key: String, beforeText: String?, newText: String): Change {
        val oldText = beforeText ?: if (key == lastKey) lastText else ""

        lastKey = key
        lastText = newText

        var prefix = commonPrefix(oldText, newText)
        if (prefix > 0 && Character.isHighSurrogate(newText[prefix - 1])) {
            prefix--
        }

        var suffix = commonSuffix(oldText, newText, prefix)
        if (suffix > 0 && Character.isLowSurrogate(newText[newText.length - suffix])) {
            suffix--
        }

        val inserted = newText.substring(prefix, newText.length - suffix)
        val deleted = oldText.substring(prefix, oldText.length - suffix)

        return Change(inserted, deleted, completedWord(newText, prefix, inserted, deleted))
    }

    fun reset() {
        lastKey = null
        lastText = ""
    }

    private fun commonPrefix(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var index = 0
        while (index < limit && a[index] == b[index]) {
            index++
        }
        return index
    }

    private fun commonSuffix(a: String, b: String, prefix: Int): Int {
        val limit = minOf(a.length, b.length) - prefix
        var count = 0
        while (count < limit && a[a.length - 1 - count] == b[b.length - 1 - count]) {
            count++
        }
        return count
    }

    private fun completedWord(
        text: String,
        index: Int,
        inserted: String,
        deleted: String
    ): String? {
        if (deleted.isNotEmpty()) return null
        if (inserted.length != 1 || isWordChar(inserted[0])) return null

        var start = index
        while (start > 0 && isWordChar(text[start - 1])) {
            start--
        }

        return if (start < index) text.substring(start, index) else null
    }

    private fun isWordChar(c: Char): Boolean {
        return Character.isLetterOrDigit(c) ||
            Character.getType(c) == Character.NON_SPACING_MARK.toInt()
    }
}