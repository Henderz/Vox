// SPDX-License-Identifier: GPL-3.0-only
// Model and speech detection settings are those of SimulateStreamingAsr.kt in the SherpaOnnxSimulateStreamingAsr sample in
// https://github.com/k2-fsa/sherpa-onnx (v2.0.4, Apache-2.0).
package helium314.keyboard.latin.dictation

import android.app.ActivityManager
import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

internal class SherpaRecognizer(private val recognizer: OfflineRecognizer) : SpeechRecognizer {
    override fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    override fun close() = recognizer.release()
}

internal class SileroDetector(private val vad: Vad) : SpeechDetector {
    override fun accept(window: FloatArray) = vad.acceptWaveform(window)

    override val isSpeech get() = vad.isSpeechDetected()

    override fun nextSegment(): LongRange? {
        if (vad.empty()) return null
        val segment = vad.front()
        vad.pop()
        return segment.start until segment.start + segment.samples.size
    }

    override fun reset() = vad.reset()

    override fun close() = vad.release()
}

internal fun loadSherpaModels(context: Context, config: DictationConfig): SpeechTools {
    val store = SpeechModel.store(context)
    val modelPackage = store.installedPackage() ?: throw ModelLoadException(false)
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    if (memory.lowMemory) throw ModelLoadException(true)

    return createSherpaTools(store, modelPackage, config, context.assets, "silero_vad.onnx")
}

/** [vadModel] is a path in [assets], or a file if that's null. */
internal fun createSherpaTools(
    store: SpeechModelStore, modelPackage: ModelPackage, config: DictationConfig, assets: AssetManager?, vadModel: String
): SpeechTools {
    fun path(name: String) = store.file(modelPackage.files.first { it.name == name }).absolutePath
    // the provider may have a config file: cpu:/path/ort.config
    val provider = if (modelPackage.config == null || config.fasterMoreMemory) "cpu" else "cpu:" + path(modelPackage.config.name)
    try {
        val recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = path("encoder.int8.onnx"),
                        decoder = path("decoder.int8.onnx"),
                        joiner = path("joiner.int8.onnx"),
                    ),
                    tokens = path("tokens.txt"),
                    modelType = "nemo_transducer",
                    numThreads = config.threads,
                    provider = provider,
                    debug = false, // would log what was said
                ),
                decodingMethod = "greedy_search",
            ),
        )
        val vad = try {
            Vad(
                assetManager = assets,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = vadModel,
                        threshold = config.speechThreshold,
                        minSilenceDuration = config.phrasePauseMs / 1000f,
                        minSpeechDuration = config.minSpeechMs / 1000f,
                        windowSize = WINDOW_SIZE,
                        maxSpeechDuration = config.shortPausesAfterMs / 1000f,
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false,
                ),
            )
        } catch (e: Throwable) {
            recognizer.release()
            throw e
        }
        return SpeechTools(SherpaRecognizer(recognizer), SileroDetector(vad))
    } catch (e: Exception) {
        throw ModelLoadException(false, e)
    } catch (e: LinkageError) { // library not available
        throw ModelLoadException(false, e)
    }
}
