// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from correct_sounds_like in src/dictation/vocabulary.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

/** Replaces the "sounds like" spellings of the vocabulary with their words. Only if exactly this spelling was heard. */
internal object SoundsLike {
    const val MAX_COUNT = 16

    enum class Problem { HIDDEN_CHARACTERS, TOO_SHORT, TOO_LONG, FULL }

    /** Spellings are separated by commas. */
    fun parse(text: String) = text.split(',').map(WordsText::line).filter { it.isNotEmpty() }

    fun problem(spellings: List<String>): Problem? = when {
        spellings.any { WordsText.hasHidden(it, false) } -> Problem.HIDDEN_CHARACTERS
        spellings.any { !isUsable(it) } -> Problem.TOO_SHORT
        spellings.any { WordsText.length(it) > VocabularySpelling.MAX_LENGTH } -> Problem.TOO_LONG
        spellings.size > MAX_COUNT -> Problem.FULL
        else -> null
    }

    /** A single letter would change ordinary words: "I" is not "AI". */
    private fun isUsable(spelling: String) = spelling.codePoints().filter { Character.isLetterOrDigit(it) }.count() >= 2

    fun apply(vocabulary: List<VocabularyTerm>, text: String): String {
        if (vocabulary.all { it.soundsLike.isEmpty() }) return text
        // the words themselves are never changed, e.g. "Next.js" if one of them sounds like "next"
        val words = vocabulary.map { WordsText.line(it.term) to null }
        val spellings = vocabulary.flatMap { word -> word.soundsLike.filter(::isUsable).map { it to WordsText.line(word.term) } }
        return WordReplacements.replace(words + spellings, text) { write, heard -> write ?: heard }
    }
}
