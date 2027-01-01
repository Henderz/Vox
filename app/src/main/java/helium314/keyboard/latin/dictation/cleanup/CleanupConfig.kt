// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/v3/config.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Which speech model the text is from. The cleanup model and its thresholds depend on it. Vox only uses [PARAKEET]. */
internal enum class SpeechSource(val id: String, val isPunctuated: Boolean) {
    PARAKEET("parakeet", false), QWEN3("qwen3", true), APPLE("apple", true)
}

/** runtime.json, which comes with the model. */
@Serializable
internal data class CleanupConfig(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("max_seq_len") val maxTokens: Int,
    @SerialName("expected_folded_matmuls") val quantizedLayers: Int,
    @SerialName("prefix_tokens") val hasPrefixTokens: Boolean = false,
    @SerialName("action_crf") val actionCrf: Crf,
    @SerialName("punct_pair") val punctuation: PunctuationWeights,
    val decode: Decode = Decode(),
    @SerialName("decode_by_asr") val decodeBySource: Map<String, Decode> = emptyMap(),
    val schema: Schema,
) {
    @Serializable
    class Decode(
        @SerialName("keep_bias") val keepBias: Double = 0.2,
        @SerialName("min_span_prob") val minSpan: Double = 0.5,
        @SerialName("min_punct_edit_prob") val minPunctuation: Double = 0.95,
        @SerialName("min_nonseam_punct_edit_prob") val minPunctuationInside: Double = 0.85,
        @SerialName("min_case_edit_prob") val minCase: Double = 0.95,
        @SerialName("delete_openers") val deleteOpeners: Boolean = false,
        @SerialName("use_itn") val writeNumbers: Boolean = true,
    )

    /**
     * [weight] has 131 values for each of the 9 edits: 64 of the word before and 64 of the word after, whether something was
     * deleted between them, whether there was a comma or dash, and whether a deleted word ended a sentence.
     */
    @Serializable
    class PunctuationWeights(val weight: List<FloatArray>, val bias: FloatArray)

    @Serializable
    class Schema(val heads: Map<String, List<String>>)

    fun decode(source: SpeechSource) = decodeBySource[source.id] ?: decode

    private fun isValid() = schemaVersion == 3 && maxTokens in 5..512 && actionCrf.isValid(ACTION_LABELS.size)
        && punctuation.weight.size == 9 && punctuation.bias.size == 9
        && punctuation.weight.all { row -> row.size == 131 && row.all { it.isFinite() } } && punctuation.bias.all { it.isFinite() }
        && (decodeBySource.values + decode).all { decode ->
            decode.keepBias.isFinite()
                && listOf(decode.minSpan, decode.minPunctuation, decode.minPunctuationInside, decode.minCase).all { it in 0.0..1.0 }
        }
        && schema.heads["action"] == ACTION_LABELS && schema.heads["punct_edit"] == PUNCTUATION_LABELS
        && schema.heads["case_edit"] == CASE_LABELS && schema.heads["span"] == SPAN_LABELS

    companion object {
        val ACTION_LABELS = listOf("KEEP", "B_OPENER", "I_OPENER", "S_FILLER", "B_FILLER", "I_FILLER", "E_FILLER", "S_RESTART",
            "B_RESTART", "I_RESTART", "E_RESTART", "B_REPARANDUM", "I_REPARANDUM", "B_CUE", "I_CUE")
        val PUNCTUATION_LABELS = listOf("KEEP_RAW", "STRIP_PUNCT", "SET_COMMA", "SET_PERIOD", "SET_QUESTION", "SET_EXCLAMATION",
            "SET_COLON", "SET_NEWLINE", "SET_BULLET")
        val CASE_LABELS = listOf("KEEP_RAW", "CAP_FIRST", "LOWER_FIRST", "ALL_CAPS")
        val SPAN_LABELS = listOf("O", "B_NUMBER", "I_NUMBER", "B_EMAIL", "I_EMAIL", "B_URL", "I_URL", "B_CODE", "I_CODE",
            "B_UNIT", "I_UNIT")

        private val json = Json { ignoreUnknownKeys = true }

        /** Null if it does not belong to a model that is supported here. */
        fun parse(text: String): CleanupConfig? =
            runCatching { json.decodeFromString<CleanupConfig>(text) }.getOrNull()?.takeIf { it.isValid() }
    }
}
