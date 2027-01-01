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
    val terms = if (useVocabulary) vocabulary.map { it.term } else emptyList()

    fun apply(heard: String) = finish(prepare(heard))

    /** The rules before the cleanup model, in the same order as in Hex. */
    fun prepare(heard: String): String {
        var text = heard
        if (useVocabulary) text = SoundsLike.apply(vocabulary, text)
        if (replaceWords) text = WordReplacements.apply(replacements, text)
        text = VocabularySpelling.apply(terms, text)
        if (spokenFormatting) text = SpokenFormatting.apply(text)
        if (removeFillers) text = RepeatedWords.apply(FillerWords.apply(text))
        return text
    }

    /** The rules after the cleanup model. */
    fun finish(cleaned: String): String {
        val text = if (fixCapitals) EnglishCasing.apply(cleaned, terms) else cleaned
        // other rules may have changed the case
        return VocabularySpelling.apply(terms, text)
    }

    companion object {
        /** Keeps everything as it was heard. */
        val NONE = TextRules(replaceWords = false, useVocabulary = false, removeFillers = false, fixCapitals = false)
    }
}
