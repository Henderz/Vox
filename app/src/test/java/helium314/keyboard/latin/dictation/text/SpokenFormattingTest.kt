// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The cases are from src/dictation/spoken_formatting.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenFormattingTest {
    private fun changes(vararg cases: Pair<String, String>) = cases.forEach { (heard, written) ->
        assertEquals(written, SpokenFormatting.apply(heard), heard)
    }

    private fun keeps(vararg cases: String) = cases.forEach { assertEquals(it, SpokenFormatting.apply(it)) }

    @Test fun breaksReplaceTheirPhrasesAndThePunctuationAround() = changes(
        "Hello. New line. Next" to "Hello.\nNext",
        "One. New paragraph. Two." to "One.\n\nTwo.",
        "one, line break, two" to "one\ntwo",
        "a NEW LINE new line b" to "a\n\nb",
    )

    @Test fun quotesBecomeQuotationMarks() = changes(
        "He said open quote hi close quote." to "He said \"hi\".",
        "He said, Open quote, hello, close quote, and left." to "He said, \"hello\", and left.",
        "open quote yes close quote then" to "\"yes\" then",
        "He said quote hello unquote." to "He said \"hello\".",
        "Quote, something, unquote, and more" to "\"something\", and more",
        "open quote a close quote and quote b unquote" to "\"a\" and \"b\"",
        "quote weekly sync unquote" to "\"weekly sync\"",
        "They said quote, check the parser. Unquote." to "They said \"check the parser.\"",
        "quote: Parser ready end quote." to "\"Parser ready\".",
        "quote, Parser ready, unquote," to "\"Parser ready\",",
        "quote Parser ready. end quote." to "\"Parser ready.\"",
        "quote are you ready? End quote." to "\"are you ready?\"",
        "quote stop! Unquote." to "\"stop!\"",
        "Quote weekly sync end quote." to "\"weekly sync\".",
    )

    @Test fun unclearQuotesStay() = keeps(
        "Can I get a quote for this",
        "quote unquote experts",
        "an unquote alone",
        "quotes and quoted text unquoted",
        "Give me a quote before the end quote please",
        "self-quote hello unquote",
        "single-quote foo unquote",
        "Send me a quote. Don't unquote that string.",
        "quote hello\nworld unquote",
        "quote hello.\rEnd quote.",
        "quote hello end\rquote",
        "quote hello. A new sentence unquote",
        "quote",
        "quote unquote",
        "quote end quote",
        "quote one two three four five six seven eight nine ten eleven twelve thirteen unquote",
    )

    @Test fun otherWordsStay() = keeps(
        "The newline character",
        "a new liner",
        "renew line items",
        "line breaker",
        "open quotes",
        "Plain text, nothing to do.",
        "",
    )
}
