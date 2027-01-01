// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/spoken_formatting.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

/**
 * Writes the spoken phrases "new line", "line break", "new paragraph", "open quote", "close quote" and "quote" … "unquote" as
 * line breaks and quotation marks. Punctuation the model puts around them goes too.
 */
internal object SpokenFormatting {
    private sealed interface Command
    private class Break(val text: String) : Command
    private data object OpenQuote : Command
    private data object CloseQuote : Command

    private val COMMANDS = listOf(
        listOf("new", "paragraph") to Break("\n\n"),
        listOf("new", "line") to Break("\n"),
        listOf("line", "break") to Break("\n"),
        listOf("open", "quote") to OpenQuote,
        listOf("close", "quote") to CloseQuote,
    )
    private const val MAX_QUOTED_WORDS = 12

    fun apply(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        var unquote: IntRange? = null // the command that closes an open "quote"
        while (i < text.length) {
            val open = unquote
            if (open != null && open.first == i) {
                unquote = null
                // the model may write the end of the sentence twice, the one inside the quotes stays
                val end = open.last + 1
                val repeated = end < text.length && text[end] in ".?!" && out.trimEnd().lastOrNull()?.let { it in ".?!" } == true
                i = emit(out, CloseQuote, text, if (repeated) end + 1 else end)
                continue
            }
            if (i == 0 || !joinsWord(text[i - 1])) {
                val found = COMMANDS.firstNotNullOfOrNull { (words, command) -> wordsEnd(text, i, words)?.let { command to it } }
                if (found != null) {
                    i = emit(out, found.first, text, found.second)
                    continue
                }
                val end = if (unquote == null) wordsEnd(text, i, listOf("quote")) else null
                val close = end?.let { unquoteAfter(text, it) }
                if (close != null) {
                    unquote = close
                    i = emit(out, OpenQuote, text, end)
                    continue
                }
            }
            out.append(text[i++])
        }
        return out.toString()
    }

    /** Where [words] end if they start at [start]. */
    private fun wordsEnd(text: String, start: Int, words: List<String>): Int? {
        var i = start
        words.forEachIndexed { number, word ->
            if (number > 0) {
                val before = i
                while (i < text.length && text[i].isWhitespace()) i++
                if (i == before) return null
            }
            if (!text.startsWith(word, i, ignoreCase = true)) return null
            i += word.length
        }
        return if (i < text.length && text[i].isLetterOrDigit()) null else i
    }

    /** The "unquote" or "end quote" that belongs to a "quote", if there are some words and no other sentence between. */
    private fun unquoteAfter(text: String, from: Int): IntRange? {
        var words = 0
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') return null
            if (c in ".?!") {
                val close = skip(text, i + 1, "")
                return if (words > 0) closeEnd(text, close)?.let { close until it } else null
            }
            if (!c.isLetterOrDigit()) {
                i++
                continue
            }
            // "the end quote" is not a command
            if (wordsEnd(text, i, listOf("end")) != null
                && text.substring(from, i).trim().substringAfterLast(' ').equals("the", true)) return null
            closeEnd(text, i)?.let { return if (words in 1..MAX_QUOTED_WORDS) i until it else null }
            if (wordsEnd(text, i, listOf("quote")) != null || words == MAX_QUOTED_WORDS) return null
            words++
            while (i < text.length && joinsWord(text[i])) i++
        }
        return null
    }

    private fun closeEnd(text: String, start: Int): Int? {
        wordsEnd(text, start, listOf("unquote"))?.let { return it }
        val end = wordsEnd(text, start, listOf("end")) ?: return null
        val quote = skip(text, end, "")
        return if (quote > end) wordsEnd(text, quote, listOf("quote")) else null
    }

    private fun skip(text: String, start: Int, also: String): Int {
        var i = start
        while (i < text.length && (isSpace(text[i]) || text[i] in also)) i++
        return i
    }

    /** Returns where the text continues. */
    private fun emit(out: StringBuilder, command: Command, text: String, end: Int): Int = when (command) {
        is Break -> {
            out.trimEnd(",;")
            out.append(command.text)
            skip(text, end, ",.;:")
        }
        OpenQuote -> {
            out.trimEnd("")
            if (out.isNotEmpty() && out.last() !in "\n([\"") out.append(' ')
            out.append('"')
            skip(text, end, ",.:")
        }
        CloseQuote -> {
            out.trimEnd(",")
            out.append('"')
            val next = skip(text, end, "")
            if (next < text.length && text[next].isLetterOrDigit()) out.append(' ')
            next
        }
    }
}
