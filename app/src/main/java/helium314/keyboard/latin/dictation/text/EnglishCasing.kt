// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/english_casing.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

/**
 * Repairs wrong capitals and sentence ends: lowercase words after a sentence, the pronoun "i", capitals in the middle of a
 * sentence for words that never have one there, and a clause that was cut off by a period because of a pause
 * ("keep the layout. Until we confirm it works"). Code, paths, links, names, titles and abbreviations stay as they are.
 */
internal object EnglishCasing {
    private fun words(list: String) = list.split(Regex("\\s+")).filter { it.isNotEmpty() }.toHashSet()

    private const val CLOSERS_AFTER_TERMINAL = "\"')]}”’»"
    private const val LEAD_OPENERS = "([{\"'“‘«"
    private const val SENTENCE_CLOSERS = ",?!;:\"”)]"
    private const val PRONOUN_OPENERS = "(\"“"
    private const val PRONOUN_CLOSERS = ",.?!;:\"”)"
    private val CONTRACTIONS = setOf("'m", "'ll", "'ve", "'d", "’m", "’ll", "’ve", "’d")

    /** Their period does not end a sentence. */
    private val ABBREVIATIONS = words("""
        al am approx apr apt assn aug ave bldg blvd bros ca capt cf ch cm co col corp ct dec dept dr ed eds eg
        est et etc ext feb fig figs fl fri ft gen gov hon hr hrs ibid ie inc jan jr jul jun kg km lb lbs llc
        ln lt ltd mar max mg mi min mm mon mr mrs ms mt mx no nos nov oct oz plc pm pp prof pt rd rep rev sat
        sc sec sen sep sept seq sgt sq sr st ste sun thu thur thurs tue tues v viz vol vols vs wed
    """)

    /** Stay lowercase at the start of a sentence. */
    private val CLI_ONLY_COMMANDS = words("""
        bunx chmod chown journalctl kubectl mkdir npm npx pnpm podman pytest rustc rustup sudo systemctl
    """)

    /** After git or cargo they show that it is a command. */
    private val CLI_SUBCOMMANDS = words("""
        branch build check checkout clippy clone commit diff fetch fmt install log merge nextest pull push
        rebase run stash status test
    """)

    /** Before "i" they show that it is not the pronoun. */
    private val NON_PRONOUN_I_PREDECESSORS = words("""
        appendix chapter char const f32 f64 flag for i16 i32 i64 i8 idx index int isize item let letter mut
        option param parameter part section size_t u16 u32 u64 u8 uint usize var variable vol. volume
    """)

    /** A capital in the middle of a sentence is always wrong for these. */
    private val PURE_CONTINUATION_WORDS = words("""
        about above across against along although among and around at because before behind below beneath
        beside besides between beyond but by despite during except for from in inside into just near nor of
        off on onto or outside over per since though through throughout to toward towards under underneath
        unless unlike until unto upon via whereas whether while with within without yet
    """)

    /** Only lowercased after one of [CLAUSE_DANGLERS]. */
    private val DANGLING_CONTINUATION_ADVERBS = words("""
        actually basically certainly definitely literally maybe perhaps probably really simply
    """)

    /** Can not end a clause. */
    private val CLAUSE_DANGLERS = words("""
        a am an and are at be been but by can could did do does for from had has have he i if in into is it
        it's may might must my of on or our she should that the their they this to was we were when whether
        which while who will with without would you your
    """)

    /** Can not start a sentence without a comma before the main clause. */
    private val TRAILING_SUBORDINATORS = words("""
        although because unless until whereas
    """)

    /** May start a sentence without making it a title. */
    private val SENTENCE_INITIAL_FUNCTION_WORDS = words("""
        and but for he here i it nor or she so that there these they this those we yet you
    """)

    private class Token(val start: Int, val end: Int, val lineStart: Boolean, val inCode: Boolean)

    /** [terms] is the custom vocabulary, capitals of its words stay. */
    fun apply(text: String, terms: List<String> = emptyList()): String {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return text
        val words = tokens.mapTo(ArrayList()) { text.substring(it.start, it.end) }
        for (i in 1 until words.size) {
            val (previous, joined) = joinFalseBreak(tokens, words, i) ?: continue
            words[i - 1] = previous
            words[i] = joined
        }
        for (i in words.indices)
            if (!tokens[i].inCode) pronounI(tokens, words, i)?.let { words[i] = it }
        // before sentence starts, so "done. and Just" gets a lowercase "just" although "and" will be "And"
        val capitalizedTerms by lazy(LazyThreadSafetyMode.NONE) { terms.mapNotNullTo(HashSet(), ::firstCapitalizedWord) }
        for (i in 1 until words.size)
            if (!tokens[i].inCode && !tokens[i].lineStart)
                strayCapital(tokens, words, i) { it in capitalizedTerms }?.let { words[i] = it }
        for (i in 1 until words.size) {
            if (tokens[i].inCode || tokens[i - 1].inCode || !endsSentence(words[i - 1], tokens[i - 1].lineStart)) continue
            capitalized(words, i)?.let { words[i] = it }
        }
        val out = StringBuilder(text.length)
        var copied = 0
        tokens.forEachIndexed { i, token ->
            out.append(text, copied, token.start).append(words[i])
            copied = token.end
        }
        return out.append(text, copied, text.length).toString()
    }

    private fun firstCapitalizedWord(term: String): String? {
        val first = term.split(Regex("[^\\p{L}\\p{N}]+")).firstOrNull { it.isNotEmpty() } ?: return null
        return if (first[0].isUpperCase()) first.lowercase() else null
    }

    private fun tokenize(text: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        var lineStart = true
        var inFence = false
        var inInlineCode = false
        while (i < text.length) {
            if (text[i].isWhitespace()) {
                if (text[i] == '\n') {
                    lineStart = true
                    inInlineCode = false
                }
                i++
                continue
            }
            val start = i
            var inCode = inFence || inInlineCode
            while (i < text.length && !text[i].isWhitespace()) {
                if (text.startsWith("```", i)) {
                    inCode = true
                    inFence = !inFence
                    inInlineCode = false
                    i += 3
                    continue
                }
                if (text[i] == '`' && !inFence) {
                    if (inInlineCode) {
                        inCode = true
                        inInlineCode = false
                    } else if ('`' in text.substring(i + 1).substringBefore('\n')) {
                        inCode = true
                        inInlineCode = true
                    }
                }
                i++
            }
            tokens.add(Token(start, i, lineStart, inCode))
            lineStart = false
        }
        return tokens
    }

    private fun Char.isLower() = this in 'a'..'z'
    private fun Char.isUpper() = this in 'A'..'Z'
    private fun String.trimStartOf(chars: String) = trimStart { it in chars }
    private fun String.trimEndOf(chars: String) = trimEnd { it in chars }

    private fun pronounI(tokens: List<Token>, words: List<String>, i: Int): String? {
        val token = words[i]
        val rest = token.trimStartOf(PRONOUN_OPENERS)
        val lead = token.dropLast(rest.length)
        val core = rest.trimEndOf(PRONOUN_CLOSERS)
        val trail = rest.substring(core.length)
        if (!core.startsWith("i")) return null
        if (core.length > 1) return if (core.substring(1) in CONTRACTIONS) lead + "I" + core.substring(1) + trail else null

        // (i), i: and a list item that starts with i.
        if ('(' in lead && ')' in trail || trail.startsWith(":") || tokens[i].lineStart && trail == "." && i + 1 < words.size) return null
        words.getOrNull(i - 1)?.let { previous ->
            if (previous.last() in "=+-*/%<>&|^[{" || previous == "!" || previous.endsWith("::")) return null
            if (previous.trimStartOf(LEAD_OPENERS).lowercase() in NON_PRONOUN_I_PREDECESSORS) return null
        }
        words.getOrNull(i + 1)?.let { next ->
            if (next.first() in "=<>+-*/%[]{}&|^" || next.startsWith("!=") || next.startsWith("::") || next.startsWith("..")) return null
        }
        return lead + "I" + trail
    }

    private fun isTitleWord(word: String) = word.length >= 2 && word[0].isUpper() && word.drop(1).all { it.isLower() }

    private fun isLowercaseWord(word: String) = word.isNotEmpty() && word.first().isLower() && word.last().isLower()
        && word.all { it.isLower() || it == '\'' || it == '’' } && word.count { it == '\'' || it == '’' } <= 1

    private fun isPronounI(word: String) = word == "I" || word.startsWith("I") && word.substring(1) in CONTRACTIONS

    private fun strayCapital(tokens: List<Token>, words: List<String>, i: Int, isTerm: (String) -> Boolean): String? {
        if (tokens[i - 1].inCode || i + 1 >= words.size || tokens[i + 1].lineStart) return null
        val core = words[i].removeSuffix(",")
        if (!isTitleWord(core)) return null
        val lower = core.lowercase()
        val isContinuation = lower in PURE_CONTINUATION_WORDS
        if (!isContinuation && lower !in DANGLING_CONTINUATION_ADVERBS) return null

        val previous = words[i - 1].removeSuffix(",").trimStartOf(PRONOUN_OPENERS)
        val previousHasComma = words[i - 1].endsWith(",")
        val previousStartsSentence = i == 1 || tokens[i - 1].lineStart || endsSentence(words[i - 2], tokens[i - 2].lineStart)
        val previousLower = previous.replace('’', '\'').lowercase()
        val previousIsAcronym = previous.count { it.isUpperCase() } >= 2
            && previous.all { it.isUpper() || it.isLower() || it in '0'..'9' || it == '\'' || it == '’' }
        if (!isLowercaseWord(previous) && !isPronounI(previous) && !previousIsAcronym
            && !(previousStartsSentence && isTitleWord(previous) && previousLower in SENTENCE_INITIAL_FUNCTION_WORDS)
        ) return null
        if (!isContinuation && (previousHasComma || previousLower !in CLAUSE_DANGLERS)) return null

        // what follows must continue the sentence, and not be a title like "watched In Bruges"
        val next = words[i + 1].trimStartOf(PRONOUN_OPENERS).trimEndOf(SENTENCE_CLOSERS).trimEnd('.')
        if (next.firstOrNull()?.isLower() != true && !isPronounI(next) && next.count { it.isUpperCase() } < 2) return null
        if ((next == "the" || next == "a" || next == "an") && i + 2 < words.size && !tokens[i + 2].lineStart
            && isTitleWord(words[i + 2].trimEndOf(SENTENCE_CLOSERS).trimEnd('.'))) return null
        if (isTerm(lower)) return null
        return lower + words[i].substring(core.length)
    }

    private fun joinFalseBreak(tokens: List<Token>, words: List<String>, i: Int): Pair<String, String>? {
        if (tokens[i].inCode || tokens[i - 1].inCode || tokens[i].lineStart) return null
        val previous = words[i - 1]
        if (!previous.endsWith('.')) return null
        val stem = previous.dropLast(1)
        if (stem.lastOrNull()?.isLower() != true || !endsSentence(previous, tokens[i - 1].lineStart)) return null
        val lower = words[i].lowercase()
        if (!isTitleWord(words[i]) || lower !in TRAILING_SUBORDINATORS) return null
        var clauseWords = 0
        for (n in i + 1 until words.size) {
            if (tokens[n].inCode || tokens[n].lineStart) return null
            clauseWords++
            val core = words[n].trimEndOf(CLOSERS_AFTER_TERMINAL)
            if (core.any { it in ",;:?—" } || core.endsWith("...")) return null
            if (core.endsWith('.') || core.endsWith('!')) break
        }
        return if (clauseWords >= 2) stem to lower else null
    }

    private fun endsSentence(word: String, atLineStart: Boolean): Boolean {
        val stem = word.trimEndOf(CLOSERS_AFTER_TERMINAL)
        if (stem.endsWith('?') || stem.endsWith('!')) return "://" !in stem
        if (!stem.endsWith('.') || stem.endsWith("..") || '…' in stem) return false
        val clean = stem.dropLast(1).trimStartOf(LEAD_OPENERS)
        if (clean.isEmpty() || clean.startsWith('-')) return false
        // initials, and numbers of a list
        if (clean.length == 1 && (clean[0].isLower() || clean[0].isUpper())) return false
        if (atLineStart && clean.all { it in '0'..'9' }) return false
        // e.g., a.m., U.S., Ph.D.
        if ('.' in clean && clean.split('.').all { part -> part.length in 1..3 && part.all { it.isLower() || it.isUpper() } }) return false
        return clean.lowercase() !in ABBREVIATIONS
    }

    /** Without quotes, punctuation and a final period, but "foo.rs" stays as it is. */
    private fun core(word: String): String {
        val open = word.trimEndOf(SENTENCE_CLOSERS)
        return if (open.endsWith('.') && '.' !in open.dropLast(1)) open.dropLast(1) else open
    }

    /** Whether the word must not get a capital at the start of a sentence, e.g. because it's a command. */
    fun staysLowercase(word: String, next: String?): Boolean {
        val core = core(word.trimStartOf(LEAD_OPENERS))
        if (core == "etc" || core == "vs" || core in CLI_ONLY_COMMANDS) return true
        if (next == null || core != "git" && core != "cargo") return false
        val argument = next.trimEndOf(SENTENCE_CLOSERS).trimEnd('.')
        return argument.startsWith('-') || argument in CLI_SUBCOMMANDS
    }

    private fun capitalized(words: List<String>, i: Int): String? {
        val rest = words[i].trimStartOf("\"“")
        val core = core(rest)
        if (!isLowercaseWord(core) || staysLowercase(words[i], words.getOrNull(i + 1))) return null
        return words[i].dropLast(rest.length) + core[0].uppercaseChar() + rest.substring(1)
    }
}
