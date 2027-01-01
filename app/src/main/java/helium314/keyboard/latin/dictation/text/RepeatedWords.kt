// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/repeats.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

/**
 * Removes stutters ("the the build") and words repeated after a pause ("check the... The design"). Only for listed words,
 * because others are repeated on purpose ("had had"). A capital in the repetition is a name ("the The Hague office").
 */
internal object RepeatedWords {
    private val WORDS = setOf("the", "a", "an", "and", "but", "or", "of", "to", "with", "we", "they", "he", "she", "you")

    private enum class Case { LOWER, CAPITALIZED, OTHER }
    private enum class Gap { SPACES, PAUSE, OTHER }

    fun apply(text: String): String {
        // words and what is between them, alternating
        val tokens = ArrayList<String>()
        var start = 0
        for (i in 1..text.length) {
            if (i < text.length && joinsWord(text[i]) == joinsWord(text[start])) continue
            tokens.add(text.substring(start, i))
            start = i
        }
        val out = StringBuilder(text.length)
        var i = 0
        while (i < tokens.size) {
            val word = tokens[i++]
            val lower = word.lowercase()
            val counts = lower in WORDS && when (caseOf(word)) {
                Case.LOWER -> true
                Case.CAPITALIZED -> isSentenceStart(out.trimEnd(::isSpace))
                Case.OTHER -> false
            }
            out.append(word)
            while (counts && i + 1 < tokens.size) {
                val gap = gapOf(tokens[i])
                val next = tokens[i + 1]
                val nextCase = caseOf(next)
                if (gap == Gap.OTHER || next.lowercase() != lower) break
                if (nextCase != Case.LOWER && !(gap == Gap.PAUSE && nextCase == Case.CAPITALIZED)) break
                i += 2
            }
        }
        return out.toString()
    }

    private fun caseOf(word: String) = when {
        word.drop(1).any { it.isUpperCase() } -> Case.OTHER
        word[0].isUpperCase() -> Case.CAPITALIZED
        else -> Case.LOWER
    }

    private fun gapOf(gap: String): Gap {
        if (gap.all(::isSpace)) return Gap.SPACES
        val rest = gap.trimStart(::isSpace)
        val after = if (rest.startsWith("...")) rest.drop(3) else if (rest.startsWith("…")) rest.drop(1) else return Gap.OTHER
        return if (after.isNotEmpty() && after.all(::isSpace)) Gap.PAUSE else Gap.OTHER
    }
}
