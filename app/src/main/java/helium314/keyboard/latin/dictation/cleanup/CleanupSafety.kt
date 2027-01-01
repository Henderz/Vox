// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/safety.rs and ../guard.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import helium314.keyboard.latin.dictation.cleanup.CleanupAction.DELETE_CORRECTION
import helium314.keyboard.latin.dictation.cleanup.CleanupAction.DELETE_FILLER
import helium314.keyboard.latin.dictation.cleanup.CleanupAction.DELETE_OPENER
import helium314.keyboard.latin.dictation.cleanup.CleanupAction.KEEP
import java.text.Normalizer

/** The words of the custom vocabulary, which are only deleted in a correction or if they are repeated. */
internal class ProtectedWords(terms: List<String> = emptyList()) {
    private val words = terms.flatMap { it.split(Regex("\\s+")) }.map(::bare).filterTo(HashSet()) { it.codePointList().size >= 2 }

    operator fun contains(word: String) = words.isNotEmpty() && bare(word) in words

    private fun bare(word: String): String {
        fun isInWord(char: Char) = char.isLetterOrDigit() || char == '_' || char.isSurrogate() || char.code.isAlphanumeric()
        return Normalizer.normalize(word.lower(), Normalizer.Form.NFC)
            .trimStart { !isInWord(it) && it != '$' && it != '#' }.trimEnd { !isInWord(it) && it != '%' }
    }
}

/**
 * Prevents the model from deleting what belongs to the sentence: numbers, negations, code, names of the vocabulary, or "like"
 * when it isn't a filler. Only keeps words, never deletes more.
 */
internal object CleanupSafety {
    private val negations = words("no not never none nothing nobody cannot neither nor without")
    private val backchannels = words("uh-huh mm-hmm mm-hm uh-uh")
    private val beforeQuote = words("""
        am is are was were be been i'm he's she's it's we're they're you're say says said go goes went
    """)
    private val quoteStarts = words("i we you he she they it let's wait stop hey wow oh what why how")
    private val objects = words("the this that these those it them him her us me you my our your his its their")
    private val modals = words("to let's lets can could will would shall should may might must")
    private val comparisonVerbs = words("""
        behave behaves behaved behaving look looks looked looking sound sounds sounded sounding feel feels felt feeling
        seem seems seemed act acts acted acting
    """)
    private val intensifiers = words("super really very so pretty totally literally kinda kind")
    private val references = words("screenshot screenshots picture image photo mockup diagram example")
    private val clauseStarts = words("""
        and but or nor so yet if when whenever while because since although though unless until whereas whether where
        i you he she we they who the a an am is are was were
    """)
    private val prepositions = words("at by for from in of on to with")
    private val notAfterRepeat = words("i you he she we they the a an my our your his her their")
    private val demonstratives = words("this that these those")

    private fun norm(word: String) = SpokenNumbers.norm(word)
    private fun plain(word: String) = norm(word).replace('’', '\'')
    private fun endsInWord(word: String) = word.endsAlphanumeric() || word.endsWithAny("'’")

    /** Punctuation must not be changed: code, links, and numbers with other characters. */
    fun isSurfaceLocked(word: String) = word.hasCjk() || word.any { it in "。、，！？：；@/\\_`-" }
        || word.hasNumeric() && norm(word).any { it !in '0'..'9' }
        || word.hasInnerCapital()
        || '.' in word && word.split('.').count { part -> part.codePointList().any { it.isAlphanumeric() } } > 1

    fun isCaseLocked(word: String) = isSurfaceLocked(word) || word.hasNumeric()

    private fun isNegation(plain: String) = plain in negations || plain.endsWith("n't")

    private fun isProtected(word: String, terms: ProtectedWords): Boolean {
        val plain = plain(word)
        if (plain in backchannels) return word in terms
        return word in terms || isCaseLocked(word) || '-' in word || isNegation(plain)
    }

    fun endsSentence(word: String) = word.trimEndOf("$CLOSING_WRAPPERS»").endsWithAny(".?!。？！")
    fun startsWithCapital(word: String) = word.trimStartOf("\"'([{“‘«").let { it.isNotEmpty() && Character.isUpperCase(it.codePointAt(0)) }

    /** "she was like we should wait", but not "it was like super flaky" */
    private fun isQuoting(words: List<String>, i: Int) = i > 0 && i + 1 < words.size && norm(words[i]) == "like"
        && plain(words[i - 1]) in beforeQuote
        && (words[i + 1].first() in "\"“‘" || plain(words[i + 1]) in quoteStarts)

    /** "I mean" in "when I mean best flight", but not in "when, I mean, we left" */
    private fun isClauseMean(words: List<String>, actions: List<CleanupAction>, i: Int) = i > 0 && i + 1 < words.size
        && actions[i] == DELETE_FILLER && actions[i + 1] == DELETE_FILLER && norm(words[i]) == "i" && norm(words[i + 1]) == "mean"
        && words[i - 1].endsAlphanumeric() && norm(words[i - 1]) in setOf("when", "whenever", "what", "whatever", "if")

    /** "I do like the layout", "we didn't like our draft" */
    private fun isVerbLike(words: List<String>, i: Int): Boolean {
        if (i == 0 || i + 1 >= words.size || norm(words[i]) != "like" || !endsInWord(words[i - 1])) return false
        val right = plain(words[i + 1])
        val isGerund = right.length >= 5 && right.endsWith("ing") && right !in setOf("anything", "everything", "nothing", "something")
        val isObject = isGerund || right in objects
        val isAnyObject = isObject || right == "a" || right == "an"
        val beforeLeft = words.getOrNull(i - 2)?.takeIf(::endsInWord)?.let(::plain)
        return when (plain(words[i - 1])) {
            "don't", "doesn't", "didn't" -> isAnyObject
            "do", "does", "did" -> isObject && beforeLeft != null && beforeLeft !in modals
            "actually", "really" -> isAnyObject && beforeLeft in setOf("i", "you", "we", "they", "who")
            else -> false
        }
    }

    /** "the word like", "behave like that", "like on the screenshot" */
    private fun isComparison(words: List<String>, actions: List<CleanupAction>, i: Int): Boolean {
        if (i == 0 || actions[i] != DELETE_FILLER && actions[i] != DELETE_OPENER || norm(words[i]) != "like") return false
        val left = norm(words[i - 1])
        val followsDirectly = words[i - 1].endsAlphanumeric()
        if (followsDirectly && left == "word") return true
        if (i + 1 == words.size || !words[i].endsAlphanumeric()) return false
        val right = norm(words[i + 1])
        if (endsSentence(words[i - 1])) return right in demonstratives || right == "the"
        if (!followsDirectly) return false
        val endsClause = i + 2 == words.size || !words[i + 1].endsAlphanumeric()
        return right in demonstratives && endsClause
            || left in comparisonVerbs && right !in intensifiers
            || i + 3 < words.size && right in setOf("on", "in")
                && norm(words[i + 2]) in setOf("the", "this", "that", "my", "your", "our") && norm(words[i + 3]) in references
    }

    private fun isLaLa(words: List<String>, i: Int) = norm(words[i]) == "la"
        && (words.getOrNull(i + 1)?.let(::norm) == "la" || words.getOrNull(i - 1)?.let(::norm) == "la")

    /** "Archive all that, that sounds good": the same word twice, but in different clauses. */
    private fun isClauseBoundary(words: List<String>, start: Int, end: Int): Boolean {
        if (end - start != 1 || start == 0 || end + 1 >= words.size || !words[start].endsWith(',')) return false
        val word = norm(words[start])
        if (word !in setOf("it", "that", "this") || norm(words[end]) != word || !words[start - 1].endsAlphanumeric()) return false
        val left = norm(words[start - 1])
        return left !in clauseStarts && !(start == 1 && left in prepositions) && plain(words[end + 1]) !in notAfterRepeat
    }

    /** "replace it actually." */
    private fun endsWithActually(words: List<String>, actions: List<CleanupAction>, start: Int, end: Int) = end - start >= 2
        && (start until end).any { actions[it] == DELETE_CORRECTION } && norm(words[end - 1]) == "actually"
        && (end == words.size || endsSentence(words[end - 1]) || words[end - 1].trimEndOf(CLOSING_WRAPPERS).endsWithAny(";:"))

    /** Whether the word after the correction can replace the protected word [i], e.g. one number another one. */
    private fun canReplace(words: List<String>, start: Int, end: Int, i: Int, terms: ProtectedWords): Boolean {
        val right = words.getOrNull(end) ?: return false
        val word = words[i]
        val plain = plain(word)
        val plainRight = plain(right)
        if (isNegation(plain)) {
            val isCue = plain == "no" && plainRight !in setOf("what", "why", "how", "where", "who", "when")
                && (start until end).any { norm(words[it]) in setOf("wait", "sorry", "mean", "meant", "instead", "rather") }
            if (!isCue && !isNegation(plainRight)) return false
        }
        if (word.hasNumeric() && !right.hasNumeric() && SpokenNumbers.number(listOf(right)) == null) return false
        if (word.hasCjk() && !right.hasCjk()) return false
        val areNames = startsWithCapital(word) && startsWithCapital(right)
        if ((isSurfaceLocked(word) || '-' in word) && !isSurfaceLocked(right) && '-' !in right && !areNames) return false
        return word !in terms || right in terms || isSurfaceLocked(right) || areNames
    }

    private fun isRepeat(words: List<String>, actions: List<CleanupAction>, from: Int, count: Int, repeat: Int) =
        repeat + count <= words.size && (0 until count).all {
            !actions[repeat + it].isDelete && norm(words[from + it]).isNotEmpty() && norm(words[from + it]) == norm(words[repeat + it])
        }

    /**
     * For each word that will be deleted, whether the same is said again after [end]. There may be fillers between, as in
     * "can't we uh can't we", and several tries, as in "I, I don't, I don't".
     */
    private fun repeated(words: List<String>, actions: List<CleanupAction>, start: Int, end: Int): BooleanArray {
        val length = end - start
        val next = arrayOfNulls<Int>(length + 1) // where it continues, only set if everything after it is valid too
        val isRepeat = BooleanArray(length)
        next[length] = length
        for (i in length - 1 downTo 0) {
            if (actions[start + i] == DELETE_FILLER && next[i + 1] != null) {
                next[i] = i + 1
                continue
            }
            next[i] = (length downTo i + 1).firstOrNull { to ->
                next[to] != null && isRepeat(words, actions, start + i, to - i, end)
                    && !(to - i == 1 && norm(words[start + i]) in setOf("no", "not", "never"))
            }
            isRepeat[i] = next[i] != null
        }
        val mask = BooleanArray(length)
        var i = (0 until length).firstOrNull { next[it] != null } ?: length
        while (i < length) {
            val to = next[i]!!
            if (isRepeat[i]) mask.fill(true, i, to)
            i = to
        }
        return mask
    }

    /** Changes [actions] of words that must not be deleted to KEEP. [paired] are parts of a correction like "Tuesday, no wait". */
    fun enforce(words: List<String>, actions: MutableList<CleanupAction>, paired: List<Boolean>, terms: ProtectedWords) {
        var start = 0
        while (start < actions.size) {
            val action = actions[start]
            if (!action.isDelete) { start++; continue }
            // fillers and a correction after them are independent
            val isFiller = action == DELETE_FILLER || action == DELETE_OPENER
            var end = start
            while (end < actions.size && if (isFiller) actions[end] == action else actions[end].isDelete) end++

            val previous = (start - 1 downTo 0).firstOrNull { !actions[it].isDelete }
            val terminal = (start until end).firstOrNull { endsSentence(words[it]) }
            if (previous != null && !endsSentence(words[previous]) && terminal != null
                && (start..terminal).any { actions[it] != DELETE_FILLER }
            ) {
                // the end of a sentence that would stay incomplete
                val count = terminal + 1 - start
                val isRepeat = isRepeat(words, actions, start, count, end)
                    && !(count == 1 && (norm(words[start]) in setOf("no", "not", "never") || !endsSentence(words[end])))
                if (!isRepeat) {
                    for (i in start..terminal) actions[i] = KEEP
                    start = terminal + 1
                    continue
                }
            }
            val isSpanPaired = start == 0 || !paired[start - 1] || actions[start - 1].isDelete
            val repeated = repeated(words, actions, start, end)
            val mustKeep = endsWithActually(words, actions, start, end) || isClauseBoundary(words, start, end)
                || (start until end).any { i ->
                    isQuoting(words, i) || isVerbLike(words, i) || isLaLa(words, i)
                        || !repeated[i - start] && isProtected(words[i], terms)
                            && !(isSpanPaired && paired[i] && canReplace(words, start, end, i, terms))
                }
            for (i in start until end) {
                if (mustKeep || isComparison(words, actions, i)) actions[i] = KEEP
                else if (isClauseMean(words, actions, i)) { actions[i] = KEEP; actions[i + 1] = KEEP }
            }
            start = end
        }
        if (actions.all { it.isDelete }) actions.fill(KEEP)
    }
}
