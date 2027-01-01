// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/post/dev_itn.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

/** Writes spoken versions and file names: "v two dot one" is "v2.1" and "main dot rs" is "main.rs". */
internal object VersionsAndFiles {
    /** File name extensions, except those that are words. */
    private val extensions = words("""
        c cpp css env gguf go graphql h hpp html java js json jsonl jsx kt lock lua md mdx ndjson nix onnx plist proto
        py rb rs scss sh sql swift tf toml ts tsx wgsl xcprivacy yaml yml zig zsh
    """)
    /** Before the extension: "types dot d dot ts". */
    private val middles = words("""
        config d gen generated min module pb spec stories test
    """)
    /** Words before "dot" in normal text. */
    private val notFileNames = words("""
        a all also am an and any are as at be been big black blue both but by can connect could did do does each eight
        even every five for four from get got green had has have he her here him his how if in into is it its just let
        little may me might must my nine no nor not of on one only onto or our over polka put red say see set seven
        she should single six small so some ten than that the their them then there these they this those three tiny
        to too two under up us use very was we were what when where white who why will with would yet you your
    """)

    private const val OPENERS = "([{\"'“‘`"
    private const val CLOSERS = ",.?!;:)]}\"'”’`"
    private val ones = "one two three four five six seven eight nine".split(' ').withIndex().associate { it.value to it.index + 1 }
    private val small = ones + ("zero ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen").split(' ')
        .withIndex().associate { it.value to if (it.index == 0) 0 else it.index + 9 }
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(' ').withIndex().associate { it.value to (it.index + 2) * 10 }
    private val writtenNumber = Regex("\\d{1,4}(?:\\.\\d{1,4})?")
    private val directory = Regex("[A-Za-z0-9_./-]+")
    private val fileName = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,62}[A-Za-z0-9]")
    private val tokens = Regex("([ \\t]*)([^ \\t]*)")

    /** A word and the spaces before it. */
    private class Token(val gap: String, val text: String) {
        val core = text.trimEndOf(CLOSERS)
        val end = text.drop(core.length)
        val isNext = gap == " " && text.isNotEmpty() && text[0] !in OPENERS
        val isDot = gap == " " && text.equals("dot", true)
    }

    private class Joined(val text: String, val count: Int)
    private class Number(val text: String, val count: Int, val end: String)

    fun apply(text: String): String =
        if (!text.contains("dot", true)) text else text.split('\n').joinToString("\n", transform = ::applyToLine)

    private fun applyToLine(line: String): String {
        val all = tokens.findAll(line).filter { it.value.isNotEmpty() }.map { Token(it.groupValues[1], it.groupValues[2]) }.toList()
        val out = StringBuilder()
        var i = 0
        while (i < all.size) {
            val rest = all.subList(i, all.size)
            val joined = version(rest) ?: file(rest)
            out.append(all[i].gap).append(joined?.text ?: all[i].text)
            i += joined?.count ?: 1
        }
        return out.toString()
    }

    private fun number(rest: List<Token>): Number? {
        val token = rest.firstOrNull()?.takeIf { it.isNext } ?: return null
        val word = token.core.lower()
        if (writtenNumber.matches(word)) return Number(word, 1, token.end)
        tens[word]?.let { ten ->
            val next = rest.getOrNull(1)
            val one = if (token.end.isEmpty() && next?.isNext == true) ones[next.core.lower()] else null
            return if (one != null) Number("${ten + one}", 2, next!!.end) else Number("$ten", 1, token.end)
        }
        small[word]?.let { return Number("$it", 1, token.end) }
        val ten = tens[word.substringBefore('-', "")] ?: return null
        return ones[word.substringAfter('-')]?.let { Number("${ten + it}", 1, token.end) }
    }

    private fun version(rest: List<Token>): Joined? {
        val first = rest[0].text
        val head = first.trimStartOf(OPENERS)
        val text = StringBuilder(first.dropLast(head.length))
        var count = 1
        if (head.length > 1 && head[0] in "vV" && writtenNumber.matches(head.drop(1))) {
            text.append(head)
        } else {
            if (!head.equals("v", true) && !head.equals("version", true)) return null
            val major = number(rest.drop(1))?.takeIf { it.end.isEmpty() } ?: return null
            text.append(head).append(if (head.length > 1) " " else "").append(major.text)
            count += major.count
        }
        var dots = 0
        while (dots < 3 && rest.getOrNull(count)?.isDot == true) {
            val next = number(rest.drop(count + 1)) ?: break
            text.append('.').append(next.text).append(next.end)
            count += 1 + next.count
            dots++
            if (next.end.isNotEmpty()) break
        }
        return if (dots > 0) Joined(text.toString(), count) else null
    }

    private fun isFileName(name: String): Boolean {
        if ("://" in name || ".." in name) return false
        val base = name.substringAfterLast('/')
        if ('/' in name && !directory.matches(name.substringBeforeLast('/'))) return false
        return fileName.matches(base) && base.any { it in 'a'..'z' || it in 'A'..'Z' } && base.lower() !in notFileNames
    }

    /** "notes dot md dot com" is not a file. */
    private fun isWebsite(rest: List<Token>, index: Int, end: String) = end.isEmpty() && rest.getOrNull(index)?.isDot == true
        && rest.getOrNull(index + 1)?.let { it.gap == " " && EmailAddresses.isDomain(it.core.lower()) } == true

    private fun file(rest: List<Token>): Joined? {
        val first = rest[0].text
        val name = first.trimStartOf(OPENERS)
        val second = rest.getOrNull(2)?.takeIf { it.isNext } ?: return null
        if (!isFileName(name) || !rest[1].isDot) return null
        val last = rest.getOrNull(4)
        if (second.text.lower() in middles && rest.getOrNull(3)?.isDot == true && last?.isNext == true
            && last.core.lower() in extensions && !isWebsite(rest, 5, last.end)
        ) return Joined("$first.${second.text.lower()}.${last.core.lower()}${last.end}", 5)
        if (second.core.lower() !in extensions || isWebsite(rest, 3, second.end)) return null
        return Joined("$first.${second.core.lower()}${second.end}", 3)
    }
}
