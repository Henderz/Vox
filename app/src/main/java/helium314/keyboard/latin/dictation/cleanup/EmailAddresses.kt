// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/post.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import java.util.Locale

/** Repairs email addresses that are only partly written: "alex.smith at example.com" is "alex.smith@example.com". */
internal object EmailAddresses {
    /** Ends of email addresses. */
    private val emailDomains = words("""
        com org net io dev ai co app edu gov ly gg xyz me uk ca de fr jp us au eu nl ch se nz in br es it info biz
    """)
    /** Files and websites, the name in an email address never ends like this. */
    private val notInNames = words("""
        rs ts tsx js jsx py go sh zsh so md mdx json jsonl ndjson toml yaml yml txt html css scss sql swift kt java rb
        php cpp hpp c h wgsl onnx gguf plist xcprivacy proto graphql tf nix lua zig csv xml pdf png jpg jpeg svg gif
        mp3 mp4 wav zip tar gz dmg pkg app exe dll log env lock bak tmp cfg ini conf com org net io dev ai edu gov xyz
        gg
    """)

    private const val OPENERS = "([{\"'“‘"
    private const val CLOSERS = ",.?!;:)]}\"'”’"
    private val spokenAt = Regex("([A-Za-z][A-Za-z0-9_-]*(?:\\.[A-Za-z][A-Za-z0-9_-]*)+)[ \\t]+[Aa][Tt][ \\t]+" +
        "([A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:(?:\\.|[ \\t]+[Dd][Oo][Tt][ \\t]+)[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+)")
    private val spokenDot = Regex("[ \\t]+[Dd][Oo][Tt][ \\t]+")
    private val address = Regex("\\b([A-Za-z]+)\\.([A-Za-z]{4,})@([A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?)")

    fun apply(text: String) = useSpokenNames(joinAt(text))

    fun isDomain(end: String) = end in emailDomains

    /** Only if the name has a dot already, so "look at example.com" doesn't change. */
    fun joinAt(text: String): String = if ('.' !in text) text else spokenAt.replace(text) { match ->
        val before = text.getOrNull(match.range.first - 1)
        val after = text.getOrNull(match.range.last + 1)
        val name = match.groupValues[1].lower()
        val host = spokenDot.replace(match.groupValues[2], ".").lower()
        val isAddress = (before == null || before.isWhitespace() || before in OPENERS)
            && (after == null || after.isWhitespace() || after in CLOSERS)
            && name.split('.').any { it.length >= 2 } && name.substringAfterLast('.') !in notInNames
            && isDomain(host.substringAfterLast('.'))
        if (isAddress) "$name@$host" else match.value
    }

    private fun isName(word: String, minLength: Int) = word.length >= minLength && word[0].isUpperCase() && word.drop(1).all { it.isLowerCase() }

    /** If the full name is in the text too, "elena.morals@example.com" gets the spelling of "Elena Morales". */
    fun useSpokenNames(text: String): String {
        if ('@' !in text) return text
        val names = text.split(Regex("\\s+")).zipWithNext().mapNotNullTo(LinkedHashSet()) { (a, b) ->
            val first = a.trimStartOf(OPENERS)
            val last = b.trimEndOf(CLOSERS).removeSuffix("'s").removeSuffix("’s")
            if (isName(first, 3) && isName(last, 4)) first.lower() to last.lower() else null
        }
        return address.replace(text) { match ->
            val (first, last, host) = match.destructured
            val lasts = names.filter { it.first == first.lower() }.map { it.second }
            val similar = lasts.filter { differsByOne(last.lower(), it) }
            if (last.lower() in lasts || similar.size != 1) match.value
            else first + "." + similar[0].likeCaseOf(last) + "@" + host
        }
    }

    private fun String.likeCaseOf(example: String) = when {
        example.all { it.isUpperCase() } -> uppercase(Locale.ROOT)
        example[0].isUpperCase() && example.drop(1).all { it.isLowerCase() } -> replaceFirstChar { it.uppercase(Locale.ROOT) }
        else -> this
    }

    /** One letter is missing, added or different. */
    private fun differsByOne(a: String, b: String): Boolean {
        if (a == b) return false
        val start = a.commonPrefixWith(b).length
        val end = a.drop(start).commonSuffixWith(b.drop(start)).length
        return maxOf(a.length, b.length) - start - end == 1
    }
}
