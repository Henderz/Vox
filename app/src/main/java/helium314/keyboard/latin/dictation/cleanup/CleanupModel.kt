// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/v3/runtime.rs, mod.rs and budget.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

internal interface TextCleaner : AutoCloseable {
    /** Returns null if it did not work or took too long, then the text must be used as it is. Never deletes [terms]. */
    fun clean(text: String, terms: ProtectedWords): String?
}

/**
 * Hex's "Clean up what I say": removes fillers, repeated words and what was corrected while speaking, adds punctuation, and
 * writes numbers and addresses as digits and symbols. Used on a single thread.
 */
internal class CleanupModel(
    private val config: CleanupConfig,
    private val tokenizer: Tokenizer,
    private val tagger: Tagger,
    private val clock: () -> Long,
    private val source: SpeechSource = SpeechSource.PARAKEET,
) : TextCleaner {
    private val prefix = if (!config.hasPrefixTokens) emptyList()
        else listOf("<asr:${source.id}>", "<style:prose>").map(tokenizer::addedToken)

    /** The first run is a lot slower, because the weights have to be read from the file. */
    fun warmUp() {
        tokenizer.windows(listOf("Um,", "so", "we", "go."), MAX_TOKENS, prefix, OVERLAP).forEach { tagger.run(it.tokens) }
    }

    override fun clean(text: String, terms: ProtectedWords): String? {
        // If there is a pause before a correction, the speech model ends the sentence: "on Tuesday. No wait, Wednesday."
        // The cleanup model doesn't look for corrections across sentences, so first try it as one sentence.
        val joined = joinCorrections(text)
        if (joined != text) {
            val cleaned = cleanSentences(joined, terms) ?: return null
            // otherwise it was not a correction, and the sentences stay as they were
            if (corrections(cleaned) < corrections(joined)) return cleaned
        }
        return cleanSentences(text, terms)
    }

    /** Only if what follows is short and no sentence of its own, unlike "I like it. No wait, I don't." */
    fun joinCorrections(text: String) = pauseBeforeCorrection.replace(text) { match ->
        val (cue, replacement) = match.destructured
        val words = replacement.split(' ')
        if (words.size > MAX_REPLACEMENT_WORDS || SpokenNumbers.norm(words[0]).replace('’', '\'').substringBefore('\'') in sentenceStarts) match.value
        else ", ${cue.lower()}, $replacement"
    }

    private fun corrections(text: String) = correction.findAll(text).count()

    private fun cleanSentences(text: String, terms: ProtectedWords): String? {
        val lines = text.split('\n')
        val atoms = lines.map(::Atoms)
        val windows = atoms.map { tokenizer.windows(it.modelWords(), minOf(config.maxTokens, MAX_TOKENS), prefix, OVERLAP) }
        val deadline = clock() + FIRST_WINDOW_MS + (windows.sumOf { it.size } - 1) * NEXT_WINDOW_MS
        val cleaned = lines.indices.map { i ->
            if (atoms[i].items.isEmpty()) return@map lines[i]
            val logits = score(atoms[i].items.size, windows[i], deadline) ?: return null
            CleanupDecoder.decode(atoms[i], logits, config, source, terms) ?: return null
        }
        return VersionsAndFiles.apply(EmailAddresses.apply(cleaned.joinToString("\n")))
    }

    private fun score(atomCount: Int, windows: List<Tokenizer.Window>, deadline: Long): List<Logits>? {
        val logits = arrayOfNulls<Logits>(atomCount)
        val margins = IntArray(atomCount)
        for (window in windows) {
            val outputs = tagger.run(window.tokens) ?: return null
            if (clock() > deadline) return null
            val tokens = Logits.fromOutputs(outputs, window.tokens.size) ?: return null
            for ((i, start) in window.starts.withIndex()) {
                // words in more than one window: the one with more text on both sides is better
                val margin = minOf(i, window.starts.lastIndex - i) + 1
                val atom = window.firstWord + i
                if (margin <= margins[atom]) continue
                margins[atom] = margin
                logits[atom] = tokens[start]
            }
        }
        return if (null in logits) null else logits.map { it!! }
    }

    override fun close() = tagger.close()

    companion object {
        private const val OVERLAP = 16
        private const val MAX_TOKENS = 256
        // Hex waits 350 ms for the first one, and up to 1 s in total. Here only inserting waits for the result, and that has
        // its own limit. Android may have removed the weights from memory, and reading them again needs some time.
        private const val FIRST_WINDOW_MS = 1000L
        private const val NEXT_WINDOW_MS = 250L

        private const val CORRECTION = "(?:no,? wait|wait,? no|no,? sorry)\\b"
        private val correction = Regex(CORRECTION, RegexOption.IGNORE_CASE)
        private val pauseBeforeCorrection = Regex("\\. +($CORRECTION)[.,] +([^.?!\n]+)", RegexOption.IGNORE_CASE)
        private const val MAX_REPLACEMENT_WORDS = 4
        private val sentenceStarts = words("""
            i you he she we they it that this these those there let don do does did is are was were not no what why how who where when
            if because but and so
        """)
    }
}
