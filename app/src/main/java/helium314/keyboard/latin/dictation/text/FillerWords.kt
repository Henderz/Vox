// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/filler_words.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

/**
 * Removes the English hesitations "um", "uh", "er" and similar. Only whole words, lowercase or with a capital at the start, so
 * "umbrella", "uh-huh" and "ER" stay. The comma or ellipsis of a filler goes with it, and its capital to the next word.
 */
internal object FillerWords {
    private val FILLERS = setOf("um", "umm", "uh", "uhh", "erm", "er", "ah")

    fun apply(text: String): String {
        val out = StringBuilder(text.length)
        var removed = false // a filler was just removed, what follows decides about the space
        var capitalize = false
        var i = 0
        while (i < text.length) {
            val end = fillerEnd(text, i)
            if (end != null) {
                out.trimEnd("")
                if (!removed) capitalize = text[i].isUpperCase() && isSentenceStart(out)
                i = afterFiller(text, end)
                removed = true
                continue
            }
            val c = text[i++]
            if (removed) {
                if (isSpace(c)) continue
                if (c == '\n') {
                    removed = false
                    capitalize = false
                    out.append(c)
                    continue
                }
                if (c in ".!?," && isSentenceStart(out)) continue
                removed = false
                if (c in ".,;:!?)]}”’…" || c == '"' && text.getOrNull(i)?.isLetterOrDigit() != true) {
                    out.trimEnd(",")
                    capitalize = false
                } else {
                    if (needsSpace(out)) out.append(' ')
                    if (capitalize) {
                        capitalize = false
                        out.append(c.uppercaseChar())
                        continue
                    }
                }
            }
            out.append(c)
        }
        if (removed) out.trimEnd(",")
        return out.toString()
    }

    private fun fillerEnd(text: String, start: Int): Int? {
        if (start > 0 && joinsWord(text[start - 1])) return null
        var end = start
        while (end < text.length && joinsWord(text[end])) end++
        val word = text.substring(start, end)
        return if (word.replaceFirstChar { it.lowercaseChar() } in FILLERS) end else null
    }

    private fun afterFiller(text: String, end: Int): Int {
        var i = skipSpaces(text, end)
        if (text.startsWith("...", i)) i += 3
        else if (i < text.length && text[i] in ",…") i++
        return skipSpaces(text, i)
    }

    private fun skipSpaces(text: String, start: Int): Int {
        var i = start
        while (i < text.length && isSpace(text[i])) i++
        return i
    }

    private fun needsSpace(out: CharSequence) = when (out.lastOrNull()) {
        null, '\n', '(', '[', '{', '“', '‘' -> false
        '"' -> out.length > 1 && !out[out.length - 2].isWhitespace()
        else -> true
    }
}

internal fun joinsWord(c: Char) = c.isLetterOrDigit() || c == '-' || c == '\'' || c == '’'

/** A space, but not a line break. */
internal fun isSpace(c: Char) = c.isWhitespace() && c != '\n' && c != '\r'

internal fun isSentenceStart(before: CharSequence) = before.lastOrNull().let { it == null || it in ".!?\n" }

/** Removes spaces and the characters [also] at the end. */
internal fun StringBuilder.trimEnd(also: String) {
    while (isNotEmpty() && (isSpace(last()) || last() in also)) setLength(length - 1)
}
