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

    override fun clean(text: String, terms: ProtectedWords): String? {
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
        // Hex's limits
        private const val FIRST_WINDOW_MS = 350L
        private const val NEXT_WINDOW_MS = 250L
    }
}
