// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.text

/** Which rules are applied to finished phrases, and their word lists. */
internal data class TextRules(
    val replaceWords: Boolean = true,
    val replacements: List<WordReplacement> = emptyList(),
    val useVocabulary: Boolean = true,
    val vocabulary: List<VocabularyTerm> = emptyList(),
    val spokenFormatting: Boolean = false,
    val removeFillers: Boolean = true,
    val fixCapitals: Boolean = true,
) {
    private val terms = if (useVocabulary) vocabulary.map { it.term } else emptyList()

    fun apply(heard: String): String {
        var text = heard
        if (replaceWords) text = WordReplacements.apply(replacements, text)
        text = VocabularySpelling.apply(terms, text)
        if (spokenFormatting) text = SpokenFormatting.apply(text)
        if (removeFillers) text = RepeatedWords.apply(FillerWords.apply(text))
        if (fixCapitals) text = EnglishCasing.apply(text, terms)
        // other rules may have changed the case
        return VocabularySpelling.apply(terms, text)
    }

    companion object {
        /** Keeps everything as it was heard. */
        val NONE = TextRules(replaceWords = false, useVocabulary = false, removeFillers = false, fixCapitals = false)
    }
}
