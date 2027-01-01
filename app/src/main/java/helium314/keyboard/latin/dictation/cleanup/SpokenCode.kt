// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/itn/code.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import helium314.keyboard.latin.dictation.cleanup.SpokenNumbers.norm
import java.util.Locale

/**
 * Writes spoken code: "foo underscore bar" is "foo_bar", "src slash main dot rs" is "src/main.rs" and "use state" is
 * "useState". The model sometimes takes normal text for code, so null is returned unless it really looks like code.
 */
internal object SpokenCode {
    /** After the name of a symbol in normal text: "slash command", "plus button". */
    private val symbolNouns = words("""
        badge badges button buttons char character characters chars command commands delimiter delimiters glyph glyphs
        icon icons key keys literal literals mark marks menu menus operator operators pill pills prefix prefixes
        prompt prompts separator separators shortcut shortcuts sign signs stroke strokes suffix suffixes symbol
        symbols syntax token tokens
    """)

    /** Before "slash" in normal text: "extra slash". */
    private val slashAdjectives = words("""
        a an bare broken double duplicate extra leading literal missing my our random single stray that the these this
        those trailing unexpected weird your
    """)

    /** Never part of an identifier, unless the user said "camel case". */
    private val notInIdentifiers = words("""
        a already also although am an and are at be because been being but can could did do does even had have he her
        him his how i its just may me might must my no nor not only or our really shall she should so still that the
        their them these they this those though unless until us very was we were what when where whether which while
        who whom whose why will would yet you your
    """)

    /** After "camel case" when talking about it: "camel case in TypeScript". */
    private val afterCamelCase = words("""
        a an and are because but could for if in of or should that the this versus vs was were when where which while
        will with without would
    """)

    /** After "dot" in normal text: "dot product". */
    private val dotNouns = words("""
        matrices matrix notation notations pitch plot plots product products
    """)

    /** File names and extensions that start with a dot: "dot env". */
    private val dotFiles = words("""
        bashrc cargo clangd config cpp css csv dockerignore editorconfig env eslintrc gguf git gitattributes github
        gitignore gitmodules go gz hpp htaccess html ini java js json jsx kt local lock log lua mailmap md mjs mp3 mp4
        nix npmrc nvmrc onnx pdf php png prettierrc py rb rs rustfmt scss sh sql ssh svg swift tar toml ts tsx txt
        vimrc wasm wav webp xml yaml yml zig zip zshrc
    """)

    /** After "use" in the name of a React hook: "use state". */
    private val hooks = words("""
        atom auth callback context debug deferred dispatch effect field focus form history hover id imperative knobs
        locale location memo motion mutation navigate optimistic params portal query reducer ref route router selector
        signal spring state store theme transition
    """)

    private val symbols = mapOf("dot" to ".", "slash" to "/", "backslash" to "\\", "colon" to ":", "dash" to "-", "hyphen" to "-",
        "minus" to "-", "underscore" to "_", "plus" to "+", "hash" to "#", "equals" to "=", "ampersand" to "&", "tilde" to "~")
    private val codeMark = Regex("[_/\\-.:@#=~+]")
    private val identifier = Regex("[a-z][a-z0-9]*")
    private val cases = words("camel snake kebab pascal title upper lower")

    private class Piece(val text: String, val isSymbol: Boolean)

    private fun pieces(norms: List<String>): List<Piece> {
        val pieces = mutableListOf<Piece>()
        var i = 0
        while (i < norms.size) {
            val word = norms[i]
            val next = norms.getOrNull(i + 1)
            when {
                word == "forward" && next == "slash" -> { pieces.add(Piece("/", true)); i++ }
                word == "colon" && next == "colon" -> { pieces.add(Piece("::", true)); i++ }
                i == 0 && word == "at" && "slash" in norms -> pieces.add(Piece("@", true))
                else -> pieces.add(Piece(symbols[word] ?: word, word in symbols))
            }
            i++
        }
        return pieces
    }

    private fun joinSymbols(pieces: List<Piece>): String? {
        val symbolCount = pieces.count { it.isSymbol }
        if (pieces.size < 2) return null
        for ((a, b) in pieces.zipWithNext()) {
            // only spelled letters can be next to each other
            if (!a.isSymbol && !b.isSymbol && !(a.text.length == 1 && (b.text.length == 1 || b.text.isAsciiDigits()))) return null
            if (a.isSymbol && a.text == "." && !b.isSymbol && b.text in dotNouns) return null
        }
        val (first, second) = pieces
        val hasCode = pieces.any { !it.isSymbol && codeMark.containsMatchIn(it.text) }
        if (!hasCode && first.isSymbol && first.text == "." && !second.isSymbol && second.text.length > 1 && second.text !in dotFiles)
            return null
        if (symbolCount == 1 && !hasCode) {
            if (pieces.last().isSymbol) return null
            if (pieces.size == 2 && second.text in symbolNouns) return null
            if (pieces.size == 3 && second.isSymbol && second.text != "_" && second.text != "::") {
                if (pieces[2].text in symbolNouns) return null
                if (second.text == "/" && first.text in slashAdjectives) return null
                if (second.text == "." && first.text in setOf("a", "an", "the", "these", "those")) return null
            }
        }
        return pieces.joinToString("") { it.text }.takeIf { codeMark.containsMatchIn(it) }
    }

    private class Word(raw: String, val norm: String) {
        val core = raw.trim { it in "\"'()[]{}“”‘’`" }.trimEndOf(CLAUSE_MARKS)
        val hasInnerCapital = core.hasInnerCapital()
    }

    private fun talksAboutCase(words: List<Word>) = words.zipWithNext().any { (a, b) -> b.norm == "case" && a.norm in cases }

    private fun camelCase(words: List<Word>) = words.withIndex().joinToString("") { (i, word) ->
        val text = if (word.hasInnerCapital) word.core else word.norm
        if (i == 0) text.replaceFirstChar { it.lowercase(Locale.ROOT) } else text.replaceFirstChar { it.uppercase(Locale.ROOT) }
    }

    private val properties = words("attribute immediate interval item property state timeout")

    /** "get user by id" */
    private fun isLookup(norms: List<String>) = norms.size >= 4 && "by" in norms.subList(2, norms.size - 1)

    private fun isIdentifier(words: List<Word>): Boolean {
        val norms = words.map { it.norm }
        if (norms.size !in 2..6 || !norms.all(identifier::matches) || talksAboutCase(words)
            || norms.any { it in notInIdentifiers } || norms.distinct().size < norms.size) return false
        if (words.any { it.hasInnerCapital }) return true
        val tail = norms.drop(1)
        return when (norms[0]) {
            "use" -> tail.any { it in hooks }
                || tail.size >= 2 && (tail[0] == "layout" && tail[1] == "effect" || tail[0] in setOf("local", "session") && tail[1] == "storage")
            "get", "set" -> tail.size == 1 && tail[0] in properties || norms[0] == "get" && isLookup(norms)
            "find", "fetch", "load", "select", "query", "delete", "remove", "lookup", "filter", "sort", "group" -> isLookup(norms)
            "on", "handle" -> when (norms.size) {
                2 -> tail[0] in setOf("blur", "change", "click", "close", "focus", "input", "keydown", "keypress", "keyup", "mousedown",
                    "mousemove", "mouseup", "press", "submit")
                3 -> tail[0] in setOf("key", "mouse", "pointer", "touch") && tail[1] in setOf("down", "enter", "leave", "move", "press", "up")
                else -> false
            }
            else -> false
        }
    }

    fun format(heard: List<String>): String? {
        val words = heard.map { Word(it, norm(it)) }.filter { it.norm.isNotEmpty() }
        val norms = words.map { it.norm }
        val pieces = pieces(norms)
        if (pieces.any { it.isSymbol }) return joinSymbols(pieces)
        val prefix = when {
            norms.take(2) == listOf("camel", "case") -> 2
            norms.take(3) == listOf("lower", "camel", "case") -> 3
            norms.firstOrNull() == "camelcase" -> 1
            else -> return if (isIdentifier(words)) camelCase(words) else null
        }
        val rest = words.drop(prefix)
        val isName = rest.size in 2..6 && rest.all { identifier.matches(it.norm) } && !talksAboutCase(rest) && rest[0].norm !in afterCamelCase
        return if (isName) camelCase(rest) else null
    }
}
