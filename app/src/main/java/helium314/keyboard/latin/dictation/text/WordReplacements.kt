// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from android/app/src/main/java/ly/anoma/hex/speech/WordReplacements.kt and
// android/app/src/main/java/ly/anoma/hex/words/WordsText.kt in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

/** Words that were heard, and what is written instead. */
@Serializable
internal data class WordReplacement(val heard: String, val write: String)

/** Replaces whole words, following the case of what was heard unless the replacement has capitals. */
internal object WordReplacements {
    const val MAX_COUNT = 1000
    const val MAX_WORDS = 8
    const val MAX_HEARD_LENGTH = 128
    const val MAX_WRITE_LENGTH = 1000

    enum class Problem { NO_LETTERS, HIDDEN_CHARACTERS, TOO_LONG, TOO_MANY_WORDS, BLANK, DUPLICATE, FULL }

    /** How an entry is stored. */
    fun cleaned(heard: String, write: String) = WordReplacement(WordsText.line(heard), WordsText.output(write))

    /** Why [entry], which must be [cleaned], can't be added to [list]. [replacing] is the index of the entry that is edited. */
    fun problem(entry: WordReplacement, list: List<WordReplacement>, replacing: Int = -1): Problem? = when {
        WordsText.hasHidden(entry.heard, false) || WordsText.hasHidden(entry.write, true) -> Problem.HIDDEN_CHARACTERS
        !WordsText.hasLetterOrDigit(entry.heard) -> Problem.NO_LETTERS
        WordsText.length(entry.heard) > MAX_HEARD_LENGTH || WordsText.length(entry.write) > MAX_WRITE_LENGTH -> Problem.TOO_LONG
        entry.heard.count { it == ' ' } >= MAX_WORDS -> Problem.TOO_MANY_WORDS
        entry.write.isBlank() -> Problem.BLANK
        list.withIndex().any { (i, it) -> i != replacing && WordsText.key(it.heard) == WordsText.key(entry.heard) } -> Problem.DUPLICATE
        replacing < 0 && list.size >= MAX_COUNT -> Problem.FULL
        else -> null
    }

    /** Only the entries that can be used, for lists that may be damaged. */
    fun valid(entries: List<WordReplacement>): List<WordReplacement> {
        val kept = ArrayList<WordReplacement>()
        for (entry in entries) {
            val clean = cleaned(entry.heard, entry.write)
            if (problem(clean, kept) == null) kept.add(clean)
        }
        return kept
    }

    private val symbolChars = setOf('-', '_', '/', '\\', '@', '#', '&', '+', '=', '~', '*', '.', '$', '%')
    private class Span(val key: String, val start: Int, val end: Int)

    private fun tokenKey(raw: String) = WordsText.key(Normalizer.normalize(raw, Normalizer.Form.NFC)).replace('’', '\'')

    /** Splits [text] into word/symbol spans so symbol-bearing heard entries ("c++", "e-mail", "next.js", "c#") keep
     * their symbols instead of collapsing "c++" to "c" and rewriting standalone "C". Trailing sentence periods and
     * outer quotes/brackets stay outside the span. */
    private fun spans(text: String): List<Span> {
        val out = ArrayList<Span>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val starts = c.isLetterOrDigit() || c in symbolChars
            if (!starts) { i++; continue }
            val from = i
            while (i < text.length) {
                val ch = text[i]
                val innerQuote = (ch == '\'' || ch == '’') && i > from && i + 1 < text.length && text[i + 1].isLetterOrDigit()
                if (ch.isLetterOrDigit() || isMark(ch) || ch in symbolChars || innerQuote) i++ else break
            }
            var s = from
            var e = i
            // Trim a trailing sentence period or ellipsis ("c++." -> "c++", "Plan C." -> "C") while keeping internal dots ("next.js").
            if (e - s >= 2 && text[e - 1] == '.' && text[e - 2] == '.') {
                while (e > s && text[e - 1] == '.') e--
            } else if (e > s && text[e - 1] == '.') {
                e--
            }
            if (s < e) {
                val sub = text.substring(s, e)
                if (WordsText.hasLetterOrDigit(sub)) out += Span(tokenKey(sub), s, e)
            }
        }
        return out
    }

    private fun entryKeys(heard: String): List<String> {
        val cleaned = WordsText.line(heard)
        if (cleaned.isEmpty()) return emptyList()
        val list = spans(cleaned)
        if (list.isEmpty()) return emptyList()
        return list.map { it.key }
    }

    private fun matchCase(write: String, like: String): String {
        val letters = like.filter(Char::isLetter)
        if (letters.length >= 2 && letters == letters.uppercase(Locale.ROOT) && letters != letters.lowercase(Locale.ROOT))
            return write.uppercase(Locale.ROOT)
        if (write.any(Char::isUpperCase)) return write
        val first = like.firstOrNull(Char::isLetter)
        return if (first?.isUpperCase() == true) write.replaceFirstChar { it.uppercase(Locale.ROOT) } else write
    }

    /** Writes each entry's output in place of its heard words, whole tokens only, following the original's case
     * unless the output has capitals of its own. */
    fun apply(entries: List<WordReplacement>, text: String) =
        replace(entries.filter { it.write.isNotBlank() }.map { it.heard to it.write }, text, ::matchCase)

    /** Replaces the first of each pair with what [write] returns for the second one and the original text. The longest match wins. */
    fun <T> replace(entries: List<Pair<String, T>>, text: String, write: (T, String) -> String): String {
        if (entries.isEmpty() || text.isEmpty()) return text
        val table = LinkedHashMap<List<String>, T>()
        for ((heard, output) in entries) {
            val cleaned = WordsText.line(heard)
            val trailingDot = cleaned.endsWith('.') && !cleaned.endsWith("..")
            val baseKeys = entryKeys(cleaned)
            val keys = if (trailingDot && baseKeys.isNotEmpty()) baseKeys.dropLast(1) + (baseKeys.last() + ".") else baseKeys
            if (keys.isEmpty() || keys.size > MAX_WORDS || table.containsKey(keys)) continue
            table[keys] = output
        }
        if (table.isEmpty()) return text
        val longest = table.keys.maxOf { it.size }
        val tokens = spans(text)
        if (tokens.isEmpty()) return text
        val out = StringBuilder(text.length)
        var copied = 0
        var index = 0
        while (index < tokens.size) {
            var matched = 0
            for (count in minOf(longest, tokens.size - index) downTo 1) {
                val window = tokens.subList(index, index + count)
                val joined = (1 until window.size).all { n ->
                    val gap = text.substring(window[n - 1].end, window[n].start)
                    gap.isNotEmpty() && gap.all { it == ' ' || it == '\t' }
                }
                if (!joined) continue
                val start = window.first().start
                var end = window.last().end
                if (end < text.length && isMark(text[end])) continue
                val baseKeys = window.map { it.key }
                val hasDot = end < text.length && text[end] == '.' &&
                    (end + 1 >= text.length || (!text[end + 1].isLetterOrDigit() && text[end + 1] != '.'))
                val dottedKeys = baseKeys.dropLast(1) + (baseKeys.last() + ".")
                val isDotted = hasDot && dottedKeys in table
                if (!isDotted && baseKeys !in table) continue
                val output = table.getValue(if (isDotted) dottedKeys else baseKeys)
                if (isDotted) end++
                out.append(text, copied, start)
                out.append(write(output, text.substring(start, end)))
                copied = end
                matched = count
                break
            }
            index += maxOf(1, matched)
        }
        return out.append(text, copied, text.length).toString()
    }
}

/** Combining marks continue the word before them. */
internal fun isMark(c: Char) = when (Character.getType(c).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
    else -> false
}

internal object WordsText {
    /** One line without spaces at the ends, and single spaces between words. */
    fun line(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ")

    fun output(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).replace("\r\n", "\n").replace('\r', '\n')

    fun hasHidden(text: String, allowLines: Boolean) = text.any {
        if (allowLines && (it == '\n' || it == '\t')) return@any false
        val type = Character.getType(it).toByte()
        // joiners are necessary for emojis and some scripts
        type == Character.CONTROL || type == Character.FORMAT && it != '\u200C' && it != '\u200D'
    }

    fun hasLetterOrDigit(text: String) = text.codePoints().anyMatch { Character.isLetterOrDigit(it) || Character.getType(it) == Character.OTHER_NUMBER.toInt() }

    fun length(text: String) = text.codePointCount(0, text.length)

    fun key(text: String) = text.lowercase(Locale.ROOT)
}
