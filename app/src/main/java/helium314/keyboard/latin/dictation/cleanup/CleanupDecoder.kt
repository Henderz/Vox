// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/v3.rs and v3/render.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import helium314.keyboard.latin.dictation.text.EnglishCasing
import java.util.Locale
import kotlin.math.exp

/** Turns what the model says into text. Only changes what the model is certain about, everything else stays as it was. */
internal object CleanupDecoder {
    private const val COMMA = 2
    private const val PERIOD = 3
    private const val QUESTION = 4
    private const val NEW_LINE = 7
    private const val BULLET = 8
    private val marks = mapOf(COMMA to ",", PERIOD to ".", QUESTION to "?", 5 to "!", 6 to ":")

    private val questionWords = words("what which who whom where whatever whichever")
    private val prepositions = words("""
        about against among at between by despite during for from in into of on onto through to toward towards under upon via with
        within without
    """)
    private val auxiliaries = words("""
        am is are was were be isn't aren't wasn't weren't do does did don't doesn't didn't have has had haven't hasn't hadn't
        can can't cannot could couldn't should shouldn't would wouldn't will won't shall may might must
    """)

    /** Null if [logits] don't belong to [atoms]. */
    fun decode(atoms: Atoms, logits: List<Logits>, config: CleanupConfig, source: SpeechSource, terms: ProtectedWords): String? {
        if (atoms.items.size != logits.size) return null
        val settings = config.decode(source)
        val emissions = logits.map { it.action.copyOf() }
        if (!settings.deleteOpeners) emissions.forEach { it.fill(Float.NEGATIVE_INFINITY, 1, 3) }
        val states = Crf.forActions(config.actionCrf, settings.keepBias).gated(emissions, settings.minSpan)
        val spans = Crf.forSpans.gatedSpans(logits.map { it.span }, settings.minSpan)
        val actions = states.mapTo(mutableListOf(), CleanupAction::of)
        CleanupSafety.enforce(atoms.items.map { it.core }, actions, states.map { it >= 11 }, terms)
        return render(atoms, logits, actions, spans, config.punctuation, settings, source)
    }

    /** The most likely choice, or 0 if its probability is below [floor]. */
    private fun choose(scores: FloatArray, floor: Double): Int {
        val highest = scores.max()
        val total = scores.sumOf { exp((it - highest).toDouble()) }
        return if (1 / total >= floor) scores.indexOfFirst { it == highest } else 0
    }

    private fun setCase(word: String, edit: Int) = when (edit) {
        1, 2 -> word.offsetByCodePoints(0, if (word.isEmpty()) 0 else 1).let { length ->
            word.take(length).let { if (edit == 1) it.uppercase(Locale.ROOT) else it.lower() } + word.drop(length)
        }
        3 -> word.uppercase(Locale.ROOT)
        else -> word
    }

    private fun isDash(char: Char) = char == '—' || char == '–'
    private fun hasDash(separator: String) = separator.any(::isDash) || "--" in separator

    /** Returns the word and what comes after it. */
    private fun setPunctuation(word: String, separator: String, edit: Int, next: String?): Pair<String, String> {
        if (edit == 0) return word to separator
        val end = word.trimEndOf(CLOSING_WRAPPERS).length
        val bare = word.take(end).trimEndOf("$CLAUSE_MARKS—–")
        val changed = bare + marks[edit].orEmpty() + word.drop(end)
        val gap = separator.filterNot { isDash(it) || it == '-' }
        return changed to when {
            edit == NEW_LINE -> "\n"
            edit == BULLET -> "\n- "
            // a dash was the only separation
            gap.isEmpty() && separator.isNotEmpty() && next != null && !next.codePointAt(0).isCjk()
                && !(bare.isNotEmpty() && bare.codePointBefore(bare.length).isCjk()) -> " "
            else -> gap
        }
    }

    /** Whether a sentence can't end after [left], e.g. after "the". */
    private fun isIncomplete(left: String, isSentenceStart: Boolean, right: String, hasQuestionWord: Boolean): Boolean {
        val word = SpokenNumbers.norm(left)
        if (word == "the" || word == "an" || left == "a" || isSentenceStart && left == "A") return true
        return !hasQuestionWord && word in prepositions && SpokenNumbers.norm(right).replace('’', '\'') in auxiliaries
    }

    private fun render(
        atoms: Atoms, logits: List<Logits>, actions: List<CleanupAction>, spans: IntArray,
        weights: CleanupConfig.PunctuationWeights, settings: CleanupConfig.Decode, source: SpeechSource
    ): String {
        val items = atoms.items
        val kept = actions.indices.filter { !actions[it].isDelete }
        val out = StringBuilder(atoms.leading)
        var isSentenceStart = true
        var isProseSentenceStart = true // not after a colon
        var hasQuestionWord = false
        var previous = -1 // last atom that was written
        var k = 0
        while (k < kept.size) {
            val first = kept[k]
            var last = first
            var word = items[first].core
            if (settings.writeNumbers && spans[first] % 2 == 1) {
                var end = first + 1
                while (end < actions.size && spans[end] == spans[first] + 1) end++
                if ((first until end).none { actions[it].isDelete }) {
                    val formatted = SpokenNumbers.format(SpanKind.entries[(spans[first] - 1) / 2], items.subList(first, end).map { it.core },
                        items.getOrNull(previous)?.core, kept.getOrNull(k + end - first)?.let { items[it].core })
                    if (formatted != null) {
                        word = formatted
                        last = end - 1
                    }
                }
            }
            k += last - first + 1
            val heard = items.subList(first, last + 1)
            if (heard.any { SpokenNumbers.norm(it.core) in questionWords }) hasQuestionWord = true
            val next = kept.getOrNull(k)
            val nextWord = next?.let { items[it].core }
            val right = next ?: actions.size
            val isSeam = right > last + 1 // something was deleted after it

            val atom = items[last]
            val hasPunctuation = atom.core.trimEndOf(CLOSING_WRAPPERS).endsWithAny(CLAUSE_MARKS) || hasDash(atom.separator)
            val features = FloatArray(131)
            logits[last].left.copyInto(features)
            if (next != null) logits[next].right.copyInto(features, 64)
            if (isSeam) features[128] = 1f
            if (atom.core.endsWith(',') || hasDash(atom.separator)) features[129] = 1f
            if ((last + 1 until right).any { items[it].core.trimEndOf(CLOSING_WRAPPERS).endsWithAny(".?!") }) features[130] = 1f
            val scores = FloatArray(9) { edit ->
                val isAllowed = edit == 0 || (edit != NEW_LINE && edit != BULLET || next != null)
                    && if (source.isPunctuated) (isSeam || hasPunctuation) && edit <= QUESTION
                        else isSeam || !hasPunctuation && edit in COMMA..QUESTION
                if (!isAllowed) return@FloatArray Float.NEGATIVE_INFINITY
                val row = weights.weight[edit]
                var sum = 0f
                for (i in row.indices) sum += row[i] * features[i]
                sum + weights.bias[edit]
            }
            val isLocked = CleanupSafety.isSurfaceLocked(word) || heard.any { CleanupSafety.isSurfaceLocked(it.core) }
            var punctuation = if (isLocked) 0
                else choose(scores, if (source.isPunctuated && !isSeam) settings.minPunctuationInside else settings.minPunctuation)
            if (!isSeam && !hasPunctuation && (punctuation == PERIOD || punctuation == QUESTION) && nextWord != null
                && isIncomplete(atom.core, isSentenceStart, nextWord, hasQuestionWord)) punctuation = 0

            var case = 0
            if (!CleanupSafety.isCaseLocked(word) && heard.none { CleanupSafety.isCaseLocked(it.core) }) {
                case = choose(logits[first].case, settings.minCase)
                val staysLowercase = EnglishCasing.staysLowercase(word, nextWord)
                if ((!isSentenceStart || staysLowercase) && case == 1) case = 0
                // the capital of a deleted sentence start
                if (isProseSentenceStart && case != 3 && !staysLowercase
                    && (previous + 1 until first).any { CleanupSafety.startsWithCapital(items[it].core) }) case = 1
            }

            val separator = if (next == null && isSeam) items.last().separator else atom.separator
            val (written, gap) = setPunctuation(setCase(word, case), separator, punctuation, nextWord)
            out.append(written).append(gap)
            isProseSentenceStart = '\n' in gap || CleanupSafety.endsSentence(written)
            isSentenceStart = isProseSentenceStart || written.trimEndOf("$CLOSING_WRAPPERS»").endsWithAny(":：")
            if (isSentenceStart) hasQuestionWord = false
            previous = last
        }
        return if (settings.writeNumbers) SpokenTimes.apply(out.toString()) else out.toString()
    }
}
