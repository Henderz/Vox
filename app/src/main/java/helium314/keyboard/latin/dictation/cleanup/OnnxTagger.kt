// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.cleanup

import java.io.File

/** Gives the outputs of the cleanup model for the tokens of a text, see [Logits.fromOutputs]. */
internal interface Tagger : AutoCloseable {
    /** Null if it did not work. */
    fun run(tokens: IntArray): FloatArray?
}

/** Runs the model with the ONNX Runtime library of sherpa-onnx, see dictation_cleanup.cpp. */
internal class OnnxTagger private constructor(private var handle: Long) : Tagger {
    override fun run(tokens: IntArray): FloatArray? =
        if (handle == 0L) null else run(handle, LongArray(tokens.size) { tokens[it].toLong() }, Logits.WIDTHS)

    override fun close() {
        release(handle)
        handle = 0
    }

    companion object {
        /** Null if the model or the library can't be loaded. */
        fun load(model: File, threads: Int): OnnxTagger? = try {
            System.loadLibrary("vox_cleanup")
            load(model.absolutePath, threads).let { if (it == 0L) null else OnnxTagger(it) }
        } catch (_: LinkageError) {
            null
        }

        @JvmStatic private external fun load(path: String, threads: Int): Long
        @JvmStatic private external fun run(handle: Long, tokens: LongArray, widths: IntArray): FloatArray?
        @JvmStatic private external fun release(handle: Long)
    }
}
