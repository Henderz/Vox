// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Silenced, the audio focus handling and the read loop are adapted from
// android/app/src/main/java/ly/anoma/hex/speech/MicCapture.kt in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors
import kotlin.math.sqrt

/** Why the microphone was stopped, other than by the user. */
enum class StopReason { SILENCE, CALL_OR_OTHER_AUDIO, MICROPHONE_MUTED, MICROPHONE_BUSY, TOO_HOT, LOW_MEMORY, LEFT_FIELD, CANT_KEEP_UP, NOT_READY_IN_TIME }

/**
 * A microphone's own noise never reads exactly 0. So a recording that starts with [SILENCED_MS] of nothing but zeros means
 * that the phone muted it (e.g. Android's microphone switch or Samsung's Modes and Routines), although it seems to work.
 */
internal class Silenced {
    private var zeros = 0
    private var live = false

    /** Returns true if the recording is muted. Must get all samples in order. */
    fun block(pcm: ShortArray, from: Int, to: Int): Boolean {
        if (live) return false
        for (i in from until to) if (pcm[i].toInt() != 0) {
            live = true
            return false
        }
        zeros += to - from
        return zeros >= msToSamples(SILENCED_MS)
    }

    companion object {
        const val SILENCED_MS = 1000
    }
}

/** Records from the microphone into an [AudioQueue], and never anywhere else. */
@RequiresApi(Build.VERSION_CODES.O)
internal class MicRecorder(
    private val context: Context,
    private val queue: AudioQueue,
    private val worker: SpeechWorker,
    private val listener: Listener,
) {
    /** Called on the main thread. */
    interface Listener {
        fun onLevel(level: Float)
        /** The microphone is off. [reason] is null if that was requested. */
        fun onRecordingStopped(reason: StopReason?)
    }

    private class Recording {
        @Volatile var stop = false
        @Volatile var reason: StopReason? = null
        /** Position in the queue and time when the last audio was read. */
        @Volatile var lastRead = 0L to 0L
        fun stop(why: StopReason?) {
            if (!stop) reason = why
            stop = true
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "Dictation microphone") }
    private val callbackExecutor = Executors.newSingleThreadExecutor { Thread(it, "Dictation microphone state") }
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private var current: Recording? = null

    val isRecording get() = current != null

    /** Position of this moment in the queue, the last bit of audio is not read yet. */
    val positionNow: Long get() {
        val (position, time) = current?.lastRead ?: return 0
        if (time == 0L) return 0
        return position + msToSamples((SystemClock.elapsedRealtime() - time).coerceIn(0, 2L * BLOCK_MS).toInt())
    }

    /** The first [muteMs] of the recording are replaced by silence, because the phone vibrates. */
    fun start(muteMs: Int) {
        if (current != null) return
        val recording = Recording()
        current = recording
        worker.isRecording = true
        queue.open()
        executor.execute {
            try {
                record(recording, msToSamples(muteMs))
            } catch (_: Exception) { // includes SecurityException when the permission was removed
                recording.stop(StopReason.MICROPHONE_BUSY)
            } finally {
                // the order is important, the model must not be unloaded before the last phrase is finished
                queue.add(QueueItem.Flush)
                worker.isRecording = false
            }
            main.post {
                if (current === recording) current = null
                listener.onRecordingStopped(recording.reason)
            }
        }
    }

    /** The microphone is released a moment later, then [Listener.onRecordingStopped] is called. */
    fun stop(reason: StopReason? = null) {
        current?.stop(reason)
    }

    fun close() {
        stop()
        executor.shutdown()
        callbackExecutor.shutdown()
    }

    @SuppressLint("MissingPermission") // checked before starting
    private fun record(recording: Recording, muteSamples: Int) {
        if (audioManager.mode == AudioManager.MODE_IN_CALL || audioManager.mode == AudioManager.MODE_IN_COMMUNICATION)
            return recording.stop(StopReason.CALL_OR_OTHER_AUDIO)
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0)
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setOnAudioFocusChangeListener({
                if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                    recording.stop(StopReason.CALL_OR_OTHER_AUDIO)
            }, main)
            .build()
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, SAMPLE_RATE * 2)) // buffer for 1 second
        var unregister: (() -> Unit)? = null
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                unregister = registerSilencedCallback(record, recording)
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            audioManager.requestAudioFocus(focusRequest) // pauses other audio, dictation works without it too
            read(record, recording, muteSamples)
        } finally {
            unregister?.invoke()
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } finally {
                record.release()
                audioManager.abandonAudioFocusRequest(focusRequest)
            }
        }
    }

    private fun read(record: AudioRecord, recording: Recording, muteSamples: Int) {
        val block = ShortArray(msToSamples(BLOCK_MS))
        val silenced = Silenced()
        var count = 0
        var emptyReads = 0
        var nextTemperatureCheck = 0
        while (!recording.stop) {
            val read = record.read(block, 0, block.size)
            if (read < 0 || read == 0 && ++emptyReads > 10) return recording.stop(StopReason.MICROPHONE_BUSY)
            if (read == 0) continue
            emptyReads = 0
            val muted = (muteSamples - count).coerceIn(0, read)
            block.fill(0, 0, muted)
            if (silenced.block(block, muted, read)) return recording.stop(StopReason.MICROPHONE_MUTED)
            count += read
            if (!queue.add(block.copyOf(read))) {
                val ready = worker.loadState == SpeechWorker.LoadState.LOADED
                return recording.stop(if (ready) StopReason.CANT_KEEP_UP else StopReason.NOT_READY_IN_TIME)
            }
            recording.lastRead = queue.position to SystemClock.elapsedRealtime()
            var energy = 0.0
            for (i in 0 until read) energy += block[i].toDouble() * block[i]
            val level = (sqrt(energy / read) / 32768).toFloat()
            main.post { if (current === recording && !recording.stop) listener.onLevel(level) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && count >= nextTemperatureCheck) {
                nextTemperatureCheck = count + 5 * SAMPLE_RATE
                val status = powerManager.currentThermalStatus
                worker.livePaused = status >= PowerManager.THERMAL_STATUS_SEVERE
                if (status >= PowerManager.THERMAL_STATUS_CRITICAL) return recording.stop(StopReason.TOO_HOT)
            }
        }
        block.fill(0)
    }

    /** Android silences a recording if another app with higher priority uses the microphone. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun registerSilencedCallback(record: AudioRecord, recording: Recording): () -> Unit {
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                if (configs.any { it.clientAudioSessionId == record.audioSessionId && it.isClientSilenced })
                    recording.stop(StopReason.MICROPHONE_BUSY)
            }
        }
        record.registerAudioRecordingCallback(callbackExecutor, callback)
        return { record.unregisterAudioRecordingCallback(callback) }
    }

    companion object {
        private const val BLOCK_MS = 100
    }
}
