// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/v3 and ios/HEXMobileTests/CleanupV3Tests.swift in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A runtime.json without any weights. */
internal fun testConfig(hasPrefixTokens: Boolean = false, maxTokens: Int = 512, layers: Int = 1, change: JSONObject.() -> Unit = { }): String {
    fun zeros(size: Int) = JSONArray(List(size) { 0.0 })
    fun zeros(rows: Int, columns: Int) = JSONArray(List(rows) { zeros(columns) })
    return JSONObject()
        .put("schema_version", 3).put("max_seq_len", maxTokens).put("expected_folded_matmuls", layers).put("prefix_tokens", hasPrefixTokens)
        .put("action_crf", JSONObject().put("start", zeros(15)).put("end", zeros(15)).put("trans", zeros(15, 15)))
        .put("punct_pair", JSONObject().put("weight", zeros(9, 131)).put("bias", zeros(9)))
        .put("decode", JSONObject().put("delete_openers", true).put("min_punct_edit_prob", 0.5))
        .put("schema", JSONObject().put("heads", JSONObject()
            .put("action", JSONArray(CleanupConfig.ACTION_LABELS)).put("punct_edit", JSONArray(CleanupConfig.PUNCTUATION_LABELS))
            .put("case_edit", JSONArray(CleanupConfig.CASE_LABELS)).put("span", JSONArray(CleanupConfig.SPAN_LABELS))))
        .apply(change).toString()
}

@RunWith(RobolectricTestRunner::class) // for org.json
class CleanupDecoderTest {
    private val keepPunctuation = 0
    private val certain = 20f

    /** Decodes [text] as if the model wanted to change it like this. By default it's certain that nothing should change. */
    private fun decode(
        text: String, punctuation: Int = keepPunctuation, source: SpeechSource = SpeechSource.QWEN3, punctuationScore: Float = certain,
        config: CleanupConfig = CleanupConfig.parse(testConfig())!!, change: (List<Logits>) -> Unit = { },
    ): String {
        config.punctuation.bias[punctuation] = punctuationScore
        val atoms = Atoms(text)
        val logits = atoms.items.map { Logits().apply { action[0] = certain; case[0] = certain; span[0] = certain } }
        change(logits)
        return CleanupDecoder.decode(atoms, logits, config, source, ProtectedWords())!!
    }

    private fun Logits.action(label: String) { action.fill(0f); action[CleanupConfig.ACTION_LABELS.indexOf(label)] = certain }
    private fun Logits.case(label: String) { case.fill(0f); case[CleanupConfig.CASE_LABELS.indexOf(label)] = certain }
    private fun List<Logits>.span(range: IntRange, kind: String) = range.forEach { i ->
        this[i].span.fill(0f)
        this[i].span[CleanupConfig.SPAN_LABELS.indexOf((if (i == range.first) "B_" else "I_") + kind)] = certain
    }

    @Test fun configIsChecked() {
        assertNotNull(CleanupConfig.parse(testConfig()))
        assertNull(CleanupConfig.parse(testConfig { put("schema_version", 4) }))
        assertNull(CleanupConfig.parse(testConfig(maxTokens = 2)))
        assertNull(CleanupConfig.parse(testConfig().replace("B_OPENER", "DELETE_OPENER")))
        assertNull(CleanupConfig.parse(testConfig { getJSONObject("punct_pair").put("weight", JSONArray("[[1]]")) }))
        assertNull(CleanupConfig.parse(testConfig { getJSONObject("decode").put("min_nonseam_punct_edit_prob", 1.1) }))
        assertNull(CleanupConfig.parse("{"))
    }

    @Test fun outputsAreChecked() {
        val values = FloatArray(2 * 158)
        assertEquals(2, Logits.fromOutputs(values, 2)?.size)
        assertNull(Logits.fromOutputs(FloatArray(15), 1))
        values[0] = Float.NaN
        assertNull(Logits.fromOutputs(values, 2))
        assertNull(CleanupDecoder.decode(Atoms("two words"), listOf(Logits()), CleanupConfig.parse(testConfig())!!, SpeechSource.PARAKEET, ProtectedWords()))
    }

    @Test fun nothingToChange() {
        for (text in listOf("  So—um—the “useState”\t", "中文 and English。", "--no-verify  https://x.test/a--b", "“hi,” she said."))
            for (source in SpeechSource.entries) assertEquals(text, decode(text, source = source))
    }

    @Test fun punctuationNextToDeletedWords() {
        assertEquals("We can ship", decode("We can, uh, ship", 1) { it[2].action("S_FILLER") })
        assertEquals("useState works", decode("useState uh, works", 3) { it[1].action("S_FILLER"); it[0].case("ALL_CAPS") })
        assertEquals("Ship it.  ", decode("Ship it, uh.  ", 3) { it[2].action("S_FILLER") })
        assertEquals("Ship it,  ", decode("Ship it, uh.  ", 6) { it[2].action("S_FILLER") }) // colon is not allowed
        assertEquals("We. can, ship.", decode("We can, ship", 3, SpeechSource.PARAKEET))
    }

    @Test fun protectedWordKeepsEverything() = assertEquals("I useState now", decode("I useState now", punctuationScore = 0f) {
        it[0].action("B_RESTART"); it[1].action("E_RESTART")
    })

    @Test fun numbersAreOnlyWrittenIfComplete() {
        assertEquals("200.", decode("two hundred uh.", 3) { it.span(0..1, "NUMBER"); it[2].action("S_FILLER") })
        assertEquals("two", decode("two hundred uh.") { it.span(0..1, "NUMBER"); it[1].action("S_FILLER"); it[2].action("S_FILLER") })
    }

    @Test fun wrongPunctuationOfSpeechModel() {
        assertEquals("It runs for an hour", decode("It runs. For an hour", 1) { it[2].case("LOWER_FIRST") })
        assertEquals("An hour. Maybe later", decode("An hour, maybe later", 3) { it[2].case("CAP_FIRST") })
        assertEquals("It runs, for an hour", decode("It runs. for an hour", 2))
        assertEquals("It runs. For an hour", decode("It runs. For an hour", 1, punctuationScore = 2f))
        assertEquals("plain words stay", decode("plain words stay", 3))
    }

    @Test fun punctuationAfterNumbersAndCode() {
        for ((word, expected) in listOf("1800," to "1800?", "2026." to "2026?", "3.14," to "3.14,", "v3.6," to "v3.6,", "useState," to "useState,",
            "main.rs," to "main.rs,", "a_b," to "a_b,", "a-b," to "a-b,", "x@y.test," to "x@y.test,")
        ) assertEquals(expected, decode("$word uh", 4) { it[1].action("S_FILLER") })
    }

    @Test fun times() = assertEquals("  at 18:00\tand from 9:00 to 17:30 local  ", decode("  at 1800\tand from 9 to 17, 30 local  "))

    @Test fun writtenCodeDoesNotChange() {
        for (case in listOf("CAP_FIRST", "ALL_CAPS")) {
            assertEquals("useState", decode("use state", punctuationScore = 0f) { it.span(0..1, "CODE"); it[0].case(case) })
            assertEquals("foo_bar", decode("foo underscore bar", punctuationScore = 0f) { it.span(0..2, "CODE"); it[0].case(case) })
            assertEquals("priya@example.com", decode("priya at example dot com", punctuationScore = 0f) { it.span(0..4, "EMAIL"); it[0].case(case) })
        }
    }

    @Test fun noLineBreakAtTheEnd() {
        for (edit in 7..8) assertEquals("hello", decode("hello uh", edit, SpeechSource.PARAKEET, 30f) { it[1].action("S_FILLER") })
        assertEquals("中文。", decode("中文。", 3, SpeechSource.PARAKEET, 30f))
    }

    @Test fun sentenceStartAfterDeletedWords() {
        for ((text, count, expected) in listOf(
            Triple("Like look at the diff.", 1, "Look at the diff."),
            Triple("I mean, you should check that.", 2, "You should check that."),
            Triple("Like if I want to run it.", 1, "If I want to run it."),
            Triple("Let's wait, let's go ahead.", 2, "Let's go ahead."),
            Triple("like look at the diff.", 1, "look at the diff."),
            Triple("Like useState is better.", 1, "useState is better."),
            Triple("Like iPhone builds pass.", 1, "iPhone builds pass."),
            Triple("Like macOS runners pass.", 1, "macOS runners pass."),
            Triple("Like src/main.rs failed.", 1, "src/main.rs failed."),
            Triple("Like https://example.com loaded.", 1, "https://example.com loaded."),
            Triple("Like foo_bar works.", 1, "foo_bar works."),
            Triple("Um, sort of walk through the steps.", 1, "Sort of walk through the steps."),
            Triple("Can you can you audit the module?", 2, "Can you audit the module?"),
            Triple("What, what should we build next?", 1, "What should we build next?"),
            Triple("uh, Can you can you check this?", 3, "Can you check this?"),
            Triple("“Um,” sort of walk through it.", 1, "Sort of walk through it."),
            Triple("Um, git status.", 1, "git status."),
            Triple("Um, cargo check", 1, "cargo check"),
            Triple("Like npm install", 1, "npm install"),
            Triple("Um, git --version", 1, "git --version"),
            Triple("Um, git history matters.", 1, "Git history matters."),
        )) assertEquals(expected, decode(text) { logits ->
            if (count == 1) logits[0].action("S_FILLER")
            else for (i in 0 until count) logits[i].action(if (i == 0) "B_RESTART" else if (i == count - 1) "E_RESTART" else "I_RESTART")
        })
        assertEquals("Close the handle. Make that a helper.", decode("Close the handle. Sorry, make that a helper.") { it[3].action("S_FILLER") })
    }

    @Test fun capitalsOnlyAtSentenceStart() {
        for ((text, index, expected) in listOf(
            Triple("Okay, should we deploy?", 1, "Okay, should we deploy?"),
            Triple("Sorry, be concise here.", 1, "Sorry, be concise here."),
            Triple("Wait, maybe check the logs.", 1, "Wait, maybe check the logs."),
            Triple("on our page we see metrics", 3, "on our page we see metrics"),
            Triple("on our page Alice sees metrics", 3, "on our page Alice sees metrics"),
            Triple("First sentence. next sentence.", 2, "First sentence. Next sentence."),
            Triple("Ready? let's ship.", 1, "Ready? Let's ship."),
            Triple("Note: check the output.", 1, "Note: Check the output."),
        )) assertEquals(expected, decode(text) { it[index].case("CAP_FIRST") })
        val config = CleanupConfig.parse(testConfig())!!
        config.punctuation.weight[2][0] = 40f
        assertEquals("once a day, make sure", decode("once a day make sure", config = config, source = SpeechSource.PARAKEET) {
            it[2].left[0] = 1f
            it[3].case("CAP_FIRST")
        })
    }

    @Test fun codeOnlyIfItLooksLikeCode() {
        for ((text, range, expected) in listOf(
            Triple("blank fill blank file rule", 0..3, "blank fill blank file rule"),
            Triple("tuple variant would be great", 0..1, "tuple variant would be great"),
            Triple("weird extra slash icon", 1..3, "weird extra slash icon"),
            Triple("Multiply by vector dot product.", 2..4, "Multiply by vector dot product."),
            Triple("Load dot env first", 1..2, "Load .env first"),
            Triple("open foo slash bar now", 1..3, "open foo/bar now"),
            Triple("edit src slash main dot rs", 1..5, "edit src/main.rs"),
            Triple("call camel case tuple variant", 1..4, "call tupleVariant"),
            Triple("call use state here", 1..2, "call useState here"),
        )) assertEquals(expected, decode(text) { it.span(range, "CODE") })
        // the model is not certain enough
        assertEquals("call use state", decode("call use state") {
            it[1].span.fill(-20f); it[1].span[0] = 1f; it[1].span[7] = 0.8f
            it[2].span.fill(-20f); it[2].span[0] = 0.8f; it[2].span[8] = 1.1f
        })
    }

    @Test fun numbersNextToOtherWords() {
        for ((text, range, expected) in listOf(
            Triple("Schema migration, ten thirteen.", 2..3, "Schema migration, ten thirteen."),
            Triple("Meet at ten thirteen.", 2..3, "Meet at 10:13."),
            Triple("If you are one hundred percent sure", 3..3, "If you are one hundred percent sure"),
            Triple("If you are one hundred percent sure", 3..5, "If you are 100% sure"),
            Triple("Whereas the second one works", 2..2, "Whereas the second one works"),
        )) assertEquals(expected, decode(text) { it.span(range, "NUMBER") })
    }

    @Test fun noSentenceEndAfterArticles() {
        for ((text, index, edit, expected) in listOf(
            Case("shouldn't we use the don't we have", 3, 4, "shouldn't we use the don't we have"),
            Case("what are the i cannot tell", 2, 4, "what are the i cannot tell"),
            Case("pick a do not skip", 1, 3, "pick a do not skip"),
            Case("Option A next step", 1, 3, "Option A. next step"),
            Case("are we ready for did you check", 3, 4, "are we ready for did you check"),
            Case("what is this used for can we remove it", 4, 4, "what is this used for? can we remove it"),
        )) {
            val config = CleanupConfig.parse(testConfig())!!
            config.punctuation.weight[edit][0] = 40f
            assertEquals(expected, decode(text, config = config, source = SpeechSource.PARAKEET) { it[index].left[0] = 1f })
        }
    }

    private data class Case(val text: String, val index: Int, val edit: Int, val expected: String)
}
