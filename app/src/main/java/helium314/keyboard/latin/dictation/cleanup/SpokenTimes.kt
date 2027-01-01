// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/clock.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import helium314.keyboard.latin.dictation.cleanup.SpokenNumbers.norm

/**
 * Writes a colon in times: "at 2.30" is "at 2:30", "at 1830" is "at 18:30" and "from 9 to 17, 30" is "from 9:00 to 17:30".
 * Only if the words around show that it's a time, so "version 2.30" and "trading at 2.30" don't change.
 */
internal object SpokenTimes {
    private const val WRAPPERS = "\"'()[]}”’"
    private val dotted = Regex("([(\"'\\[]*)(\\d{1,2})\\.([0-5]\\d)(am|pm)?([,.?!;:)\"'\\]]*)", RegexOption.IGNORE_CASE)
    private val leads = words("at by around until till til before after from between")
    private val halves = words("am pm a.m p.m a.m. p.m.")
    private val anchors = words("hours local utc gmt est pst cet")
    private val amountLeads = words("""
        priced trading trades traded valued sold selling costs cost rated capped pegged peaked pinned locked measured clocked
        benchmarked stayed
    """)
    private val amountFollowers = words("""
        percent percentage per times x a an each apiece points point gb mb kb tb ms ns us ghz mhz khz hz fps db px rem em people
        words lines items requests records users files rows columns ports years dollars
    """)
    private val otherLeads = words("in since year port rfc iso over under")

    private fun endsSentence(word: String) = word.trimEndOf(WRAPPERS).endsWithAny(".?!")

    /** Whether a time can follow [word], e.g. "at". */
    fun isTimeLead(word: String) = !word.trimEndOf(WRAPPERS).endsWithAny(CLAUSE_MARKS) && norm(word) in leads

    fun isTimeFollower(word: String) = norm(word).let { it in halves || it in anchors || it == "o'clock" }

    private fun isAmount(word: String) = SpokenNumbers.isAmountWord(word) || word in amountFollowers

    /** The words around the one at [index] as far as they are in the same sentence. */
    private class Context(words: List<String>, index: Int, next: Int = index + 1) {
        private val isStart = index > 0 && endsSentence(words[index - 1])
        val lead = if (isStart) "" else norm(words.getOrElse(index - 1) { "" })
        val beforeLead = if (isStart) "" else norm(words.getOrElse(index - 2) { "" })
        val next = norm(words.getOrElse(next) { "" })
        val isAnchored = this.next in anchors
            || this.next in setOf("your", "my", "our") && norm(words.getOrElse(next + 1) { "" }) == "time"
        val isTime = lead !in otherLeads && beforeLead !in otherLeads && beforeLead !in amountLeads && !isAmount(this.next)
            && (lead in leads || isAnchored)
    }

    private fun fourDigits(word: String, context: Context): String? {
        val digits = word.trimEndOf(CLAUSE_MARKS)
        if (!context.isTime || digits.length != 4 || !digits.isAsciiDigits()) return null
        val hour = digits.take(2).toInt()
        if (hour > 23 || digits.drop(2).toInt() > 59 || !context.isAnchored && (hour == 19 || hour == 20)) return null
        return digits.take(2) + ":" + digits.drop(2) + word.drop(4)
    }

    private fun withDot(word: String, context: Context): String? {
        val (wrapper, hour, minute, half, end) = dotted.matchEntire(word)?.destructured ?: return null
        if (hour.toInt() !in 1..23) return null
        val next = if (end.isEmpty()) context.next else ""
        if (isAmount(next)) return null
        val isCertain = half.isNotEmpty() || next in halves || next == "o'clock"
        if (!isCertain && (context.lead !in leads || context.beforeLead in amountLeads)) return null
        return "$wrapper$hour:$minute$half$end"
    }

    fun apply(text: String): String {
        val spans = Regex("[^\\s\\p{Z}]+").findAll(text).toList()
        val heard = spans.map { it.value }
        val written = heard.withIndex().mapTo(mutableListOf()) { (i, word) ->
            if (word.none { it.isDigit() }) return@mapTo word
            val context = Context(heard, i)
            fourDigits(word, context) ?: withDot(word, context) ?: word
        }
        var i = 0
        while (i + 3 < heard.size) {
            val minute = heard[i + 3].trimEndOf(CLAUSE_MARKS)
            val to = heard[i + 2].removeSuffix(",")
            fun isHour(word: String) = word.isAsciiDigits() && word.length <= 3 && word.toInt() <= 23
            if (heard[i + 1] in setOf("to", "until", "through") && isHour(heard[i]) && to != heard[i + 2] && isHour(to)
                && minute.length == 2 && minute.isAsciiDigits() && minute.toInt() <= 55 && minute.toInt() % 5 == 0
                && (i == 0 || !endsSentence(heard[i - 1])) && Context(heard, i, i + 4).isTime
            ) {
                written[i] = heard[i] + ":00"
                written[i + 2] = "$to:${heard[i + 3]}"
                written[i + 3] = ""
                i += 3
            }
            i++
        }
        val result = StringBuilder()
        var copied = 0
        for ((span, word) in spans zip written) {
            if (word.isNotEmpty()) result.append(text, copied, span.range.first).append(word)
            copied = span.range.last + 1
        }
        return result.append(text, copied, text.length).toString()
    }
}
