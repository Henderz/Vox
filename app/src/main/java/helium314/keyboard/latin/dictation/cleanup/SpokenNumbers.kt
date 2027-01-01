// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/itn.rs and itn/time.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import java.util.Locale

/** What a part of the text is, according to the model. */
internal enum class SpanKind { NUMBER, EMAIL, URL, CODE, UNIT }

/**
 * Writes spoken numbers, amounts, times, units, email addresses and links the way they are read: "two hundred fifty
 * milliseconds" is "250 milliseconds". Only for parts that were found by the model. Returns null if something is not
 * completely understood, then it must stay as it was heard.
 */
internal object SpokenNumbers {
    private val ones = ("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen " +
        "seventeen eighteen nineteen").split(' ').withIndex().associate { it.value to it.index.toLong() } + ("oh" to 0L)
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(' ')
        .withIndex().associate { it.value to (it.index + 2) * 10L }
    private val scales = mapOf("thousand" to 1_000L, "million" to 1_000_000L, "billion" to 1_000_000_000L)
    private val ordinals = ("first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth thirteenth " +
        "fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth").split(' ').withIndex()
        .associate { it.value to it.index + 1L } + ("twentieth thirtieth fortieth fiftieth sixtieth seventieth eightieth ninetieth")
        .split(' ').withIndex().associate { it.value to (it.index + 2) * 10L }
    private val currencies = mapOf("dollar" to "$", "dollars" to "$", "buck" to "$", "bucks" to "$", "euro" to "€", "euros" to "€",
        "pound" to "£", "pounds" to "£")
    private val units = pairs("""
        millisecond:millisecond milliseconds:milliseconds ms:ms second:second seconds:seconds sec:s secs:s minute:minute
        minutes:minutes min:min mins:min hour:hour hours:hours hr:hr hrs:hrs kilogram:kg kilograms:kg kilo:kg kilos:kg gram:g
        grams:g milligram:milligram milligrams:milligrams pound:lb pounds:lb ounce:oz ounces:oz kilometer:km kilometers:km
        kilometre:km kilometres:km meter:m meters:m metre:m metres:m centimeter:cm centimeters:cm millimeter:mm millimeters:mm
        mile:mi miles:mi foot:ft feet:ft inch:in inches:in byte:B bytes:B kilobyte:KB kilobytes:KB megabyte:MB megabytes:MB
        meg:MB megs:MB gigabyte:GB gigabytes:GB gig:GB gigs:GB terabyte:TB terabytes:TB hertz:Hz kilohertz:kHz megahertz:MHz
        gigahertz:GHz watt:W watts:W kilowatt:kW kilowatts:kW volt:V volts:V amp:A amps:A pixel:px pixels:px mph:mph
    """)
    private val symbols = pairs("""
        at:@ dot:. period:. point:. slash:/ backslash:\ dash:- hyphen:- minus:- underscore:_ plus:+ hash:# pound:#
        question:? equals:= ampersand:& tilde:~
    """) + ("colon" to ":")
    private val webDomains = words("com org net io dev ai co app edu gov ly gg xyz me uk ca de fr jp sh so to")
    private val clockAnchors = words("hours local utc gmt est pst cet")

    private fun pairs(list: String) = list.split(' ', '\n').filter { it.isNotBlank() }.associate { it.substringBefore(':') to it.substringAfter(':') }

    private val integer = Regex("(?:\\d{1,3}(?:,\\d{3})+|\\d+)")
    private val decimal = Regex("(?:\\d{1,3}(?:,\\d{3})+|\\d+)\\.\\d+")
    private val written = Regex("(?:[$€£]?\\d[\\d,]*(?:\\.\\d+)?(?:%|k|st|nd|rd|th)?|\\d{1,2}:\\d{2}(?:am|pm)?)")
    private val hostDomain = Regex("[a-z0-9]\\.([a-z]{2,})$")
    private val leading = Regex("^[(\\[{\"“‘—–]+")
    private val trailing = Regex("[,.?!:;)\\]}”’\"]+$")

    private fun digit(word: String) = ones[word]?.takeIf { it < 10 } ?: word.takeIf { it.length == 1 && it.isAsciiDigits() }?.toLong()

    /** Whether it's a unit or currency. */
    fun isAmountWord(word: String) = word in units || word in currencies

    /** Lowercase without quotes, brackets and punctuation. */
    fun norm(word: String) = word.trim { it in "\"'()[]{}“”‘’`" }.trimEndOf(CLAUSE_MARKS).lower()

    private fun norms(words: List<String>) = words.map(::norm).filter { it.isNotEmpty() }

    private fun grouped(number: Long) = String.format(Locale.ROOT, "%,d", number)
    private fun twoDigits(number: Long) = number.toString().padStart(2, '0')

    /** Single digits like "eight eight four one". */
    private fun isDigits(words: List<String>) = words.size >= 2 && words.all { digit(it) != null }

    private enum class Last { ONE, TEEN, TEN, HUNDRED, SCALE, NUMBER }

    /** Also understands round hundreds like "twenty four hundred". */
    private fun whole(words: List<String>): Long? {
        if (words.isEmpty() || isDigits(words)) return null
        if (words.size == 1 && integer.matches(words[0])) return words[0].replace(",", "").toLongOrNull()
        var total = 0L
        var current = 0L
        var last: Last? = null
        for (word in words) {
            val one = ones[word]
            val ten = tens[word]
            when {
                word == "and" -> if (last != Last.HUNDRED && last != Last.SCALE) return null
                word.isAsciiDigits() -> {
                    if (last != null) return null
                    current = word.toLongOrNull() ?: return null
                    last = Last.NUMBER
                }
                one != null -> {
                    if (word == "oh" || last == Last.ONE || last == Last.TEEN || last == Last.NUMBER || last == Last.TEN && one >= 10) return null
                    current += one
                    last = if (one >= 10) Last.TEEN else Last.ONE
                }
                ten != null -> {
                    if (last == Last.ONE || last == Last.TEEN || last == Last.TEN || last == Last.NUMBER) return null
                    current += ten
                    last = Last.TEN
                }
                word == "hundred" -> {
                    if (last == Last.HUNDRED || current >= 100) return null
                    current = maxOf(current, 1) * 100
                    last = Last.HUNDRED
                }
                else -> {
                    val scale = scales[word] ?: return null
                    val scaled = maxOf(current, 1)
                    if (last == Last.SCALE || scaled > Long.MAX_VALUE / scale / 2 || total > Long.MAX_VALUE / 2) return null
                    total += scaled * scale
                    current = 0
                    last = Last.SCALE
                }
            }
        }
        return total + current
    }

    private class Number(val whole: Long?, val written: String)

    private fun value(words: List<String>): Number? {
        if (words.size == 1 && decimal.matches(words[0])) return Number(null, words[0].replace(",", ""))
        val point = words.indexOf("point")
        if (point < 0) return whole(words)?.let { Number(it, it.toString()) }
        val fraction = words.drop(point + 1)
        if (fraction.isEmpty()) return null
        val whole = if (point == 0) 0 else whole(words.take(point)) ?: return null
        val digits = fraction.map { digit(it)?.toString() ?: it.takeIf { word -> word.isAsciiDigits() } ?: return null }
        return Number(null, "$whole." + digits.joinToString(""))
    }

    private fun hour(word: String) = whole(listOf(word))?.takeIf { it in 1..12 }

    /** [afterTimeWord] if the word before is e.g. "at". Two numbers without any sign that they are a time are not changed. */
    private fun time(words: List<String>, afterTimeWord: Boolean, beforeTimeWord: Boolean): String? {
        if (words.size < 2) return null
        var core = words
        var half = ""
        if (core.last() in setOf("am", "pm", "a.m", "p.m")) {
            half = core.last().replace(".", "")
            core = core.dropLast(1)
        } else if (core.size >= 3 && core.last() == "m" && core[core.size - 2] in setOf("a", "p")) {
            half = core[core.size - 2] + "m"
            core = core.dropLast(2)
        }
        val isAnchored = core.lastOrNull() in clockAnchors
        if (isAnchored) core = core.dropLast(1)
        fun withHalf(time: String) = if (half.isEmpty()) time else "$time $half"
        if (core.size == 2 && core[1].replace('’', '\'') == "o'clock") return hour(core[0])?.let { withHalf("$it:00") }
        if (half.isNotEmpty() && core.size == 1) return hour(core[0])?.let { "$it $half" }
        if (core.size < 2) return null

        val isCertain = half.isNotEmpty() || isAnchored || beforeTimeWord
        if (!isCertain && !afterTimeWord) return null
        val split = if (core.size >= 3 && core[0] == "twenty" && core[1] in setOf("one", "two", "three")) 2 else 1
        val hour = (if (half.isEmpty()) whole(core.take(split))?.takeIf { it <= 23 } else hour(core[0])) ?: return null
        if (!isCertain && (hour == 19L || hour == 20L)) return null // may be a year
        val rest = core.drop(split)
        if (rest[0] == "oh" && rest.size == 2) {
            // otherwise "four oh one" is not a time
            if (half.isEmpty()) return null
            return whole(rest.drop(1))?.takeIf { it in 1..9 }?.let { "$hour:${twoDigits(it)} $half" }
        }
        val isWritten = rest.size == 1 && rest[0].length == 2 && rest[0].isAsciiDigits()
        val minute = whole(rest)?.takeIf { it <= 59 && (isWritten || it >= 10) } ?: return null
        return withHalf("$hour:${twoDigits(minute)}")
    }

    /** [before] and [after] are the words next to it. */
    fun number(words: List<String>, before: String? = null, after: String? = null): String? {
        val norms = norms(words)
        val last = norms.lastOrNull() ?: return null
        val front = norms.dropLast(1)
        if (after != null && norm(after) in setOf("hundred", "thousand", "million", "billion", "trillion")) return null
        if (front.isEmpty() && written.matches(last)) return words[0]

        if (norms.size >= 4 && (last == "cent" || last == "cents")) {
            val at = norms.indexOfFirst { it in currencies }
            if (at > 0) {
                val whole = whole(norms.take(at))
                val cents = whole(norms.subList(at + 1, norms.size - 1).let { if (it.firstOrNull() == "and") it.drop(1) else it })
                if (whole != null && cents != null && cents < 100) return currencies[norms[at]] + grouped(whole) + "." + twoDigits(cents)
            }
        }
        if (front.isNotEmpty()) {
            val value by lazy { value(front) }
            currencies[last]?.let { symbol -> value?.let { return symbol + (it.whole?.let(::grouped) ?: it.written) } }
            if (last == "percent" || last == "percentage") value?.let { return it.written + "%" }
        }
        time(norms, before != null && SpokenTimes.isTimeLead(before), after != null && SpokenTimes.isTimeFollower(after))?.let { return it }
        ordinals[last]?.let { ordinal ->
            val suffix = when (ordinal) { 1L -> "st"; 2L -> "nd"; 3L -> "rd"; else -> "th" }
            if (front.isEmpty()) {
                val isProse = after != null && norm(after) in setOf("one", "ones") || last == "second" && before != null
                    && norm(before) in setOf("a", "another", "each", "every", "one", "per", "split")
                return if (isProse) null else "$ordinal$suffix"
            }
            whole(front)?.let { return "${it + ordinal}$suffix" }
        }
        if (front.isNotEmpty() && (last == "k" || last == "grand")) whole(front)?.let { return "${it}k" }
        if (isDigits(norms)) return norms.joinToString("") { digit(it).toString() }
        if (norms.size >= 3 && norms[norms.size - 2] == "oh") { // "twelve oh eight"
            val whole = whole(norms.dropLast(2))
            val digit = digit(last)
            if (whole != null && digit != null && whole in 10..99) return "${whole}0$digit"
        }
        return value(norms)?.written
    }

    fun unit(words: List<String>): String? {
        val norms = norms(words)
        if (norms.size < 2) return null
        val last = norms.last()
        if (norms.size >= 3 && norms[norms.size - 2].removeSuffix("s") == "degree" && (last == "fahrenheit" || last == "celsius"))
            value(norms.dropLast(2))?.let { return it.written + if (last == "celsius") " °C" else " °F" }
        val unit = units[last] ?: return null
        val value = value(norms.dropLast(1)) ?: return null
        // "twenty second" is not "20 second"
        if (last in setOf("second", "minute", "hour", "milligram") && value.whole != null && value.whole != 1L) return null
        return "${value.written} $unit"
    }

    private fun join(norms: List<String>): String {
        val text = StringBuilder()
        var i = 0
        while (i < norms.size) {
            val next = norms.getOrNull(i + 1)
            if (norms[i] == "forward" && next == "slash") { text.append('/'); i++ }
            else text.append(symbols[norms[i]] ?: norms[i])
            i++
        }
        return text.toString()
    }

    fun email(words: List<String>): String? {
        val norms = norms(words)
        val at = norms.indexOf("at")
        if (at < 0 && norms.none { '@' in it }) return null
        if (at >= 0) {
            val name = norms.take(at)
            // other words before the address are not a part of it: "be ops at example.io"
            if (name.isEmpty() || name.zipWithNext().any { (a, b) -> a !in symbols && b !in symbols }) return null
        }
        val joined = join(norms)
        if (joined.count { it == '@' } != 1 || joined.startsWith('@')) return null
        val host = joined.substringAfter('@')
        val domain = host.substringAfterLast('.', "")
        return joined.takeIf { domain.codePointList().size >= 2 && domain.codePointList().all(Character::isAlphabetic) }
    }

    fun url(words: List<String>): String? {
        val norms = norms(words)
        if (norms.isEmpty()) return null
        val joined = join(norms)
        if (joined.startsWith("http://") || joined.startsWith("https://") || joined.startsWith("www.")) return joined
        val domain = hostDomain.find(joined.substringBefore('/'))?.groupValues?.get(1)
        return joined.takeIf { domain in webDomains && ('/' in joined || "dot" in norms) }
    }

    /** Keeps the punctuation around [words]. [before] and [after] are the words next to it that were not deleted. */
    fun format(kind: SpanKind, words: List<String>, before: String? = null, after: String? = null): String? {
        val cores = words.toMutableList()
        val lead = leading.find(cores.first())?.value?.takeIf { it.length < cores.first().length }.orEmpty()
        cores[0] = cores[0].substring(lead.length)
        val trail = trailing.find(cores.last())?.value?.takeIf { it.length < cores.last().length }.orEmpty()
        cores[cores.lastIndex] = cores.last().dropLast(trail.length)
        val inClauseBefore = before?.takeIf { !it.trimEndOf(CLOSING_WRAPPERS).endsWithAny(CLAUSE_MARKS) }
        val inClauseAfter = after?.takeIf { trail.none { mark -> mark in CLAUSE_MARKS } }
        val formatted = when (kind) {
            SpanKind.NUMBER -> number(cores, inClauseBefore, inClauseAfter)
            SpanKind.UNIT -> unit(cores)
            SpanKind.EMAIL -> email(cores)
            SpanKind.URL -> url(cores)
            SpanKind.CODE -> SpokenCode.format(cores)
        }
        return formatted?.let { lead + it + trail }
    }
}
