// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import helium314.keyboard.latin.dictation.cleanup.ProtectedWords

/** Gets the phrases of a recording. The draft of the pad is one, others may follow (e.g. a spoken instruction). */
interface PhraseReceiver {
    /** If false, audio for this receiver is skipped. Read on the speech thread. */
    val isActive: Boolean
    /** The phrase [id] is still being spoken, [text] replaces what was heard before. */
    fun onLive(id: Long, text: String)
    /** The phrase [id] is finished, [text] is empty if there was nothing to understand. */
    fun onPhrase(id: Long, text: String)
}

internal sealed interface QueueItem {
    class Audio(val pcm: ShortArray) : QueueItem
    /** Finish the current phrase, then call [done]. What follows is for [receiver]. */
    class Switch(val receiver: PhraseReceiver, val done: () -> Unit = { }) : QueueItem
    /** Forget the audio of the phrase, but only if [phraseId] is still being spoken. */
    class Discard(val phraseId: Long) : QueueItem
    /** Improve [text], which never contains what is spoken now. [done] gets null if it did not work. */
    class Clean(val text: String, val terms: ProtectedWords, val done: (String?) -> Unit) : QueueItem
    /** The microphone stopped: finish the current phrase. */
    data object Flush : QueueItem
    /** Forget everything. */
    data object Reset : QueueItem
}

/**
 * Audio waiting to be transcribed, only in memory, together with commands at their position in the audio.
 * Written by the main and recording threads, read by the speech thread.
 */
internal class AudioQueue(@Volatile var maxSamples: Int) {
    private class Pending(val position: Long, val item: QueueItem)

    private val lock = Object()
    private val items = ArrayDeque<QueueItem>()
    private val pending = ArrayDeque<Pending>() // commands for audio that has not been read from the microphone yet
    private var recorded = 0L
    private var waiting = 0
    private var woken = false
    private var isOpen = false
    private var isProcessing = false

    val waitingSamples get() = synchronized(lock) { waiting }
    val isEmpty get() = synchronized(lock) { items.isEmpty() }
    /** True while there are items, or the last one is still being processed. */
    val isBusy get() = synchronized(lock) { items.isNotEmpty() || isProcessing }
    /** Number of samples added so far. */
    val position get() = synchronized(lock) { recorded }

    /** Must be called before recording starts. Until [QueueItem.Flush] is added, commands may have a position in the future. */
    fun open() = synchronized(lock) { isOpen = true }

    /** Returns false if the queue is full, then nothing is added. */
    fun add(pcm: ShortArray): Boolean = synchronized(lock) {
        if (waiting + pcm.size > maxSamples) return false
        var from = 0
        while (pending.isNotEmpty() && pending.first().position < recorded + pcm.size) {
            val next = pending.removeFirst()
            val to = (next.position - recorded).toInt().coerceAtLeast(from)
            addAudio(pcm, from, to)
            items.addLast(next.item)
            from = to
        }
        addAudio(pcm, from, pcm.size)
        recorded += pcm.size
        lock.notifyAll()
        true
    }

    private fun addAudio(pcm: ShortArray, from: Int, to: Int) {
        if (to <= from) return
        items.addLast(QueueItem.Audio(pcm.copyOfRange(from, to)))
        waiting += to - from
    }

    /** [position] may be after the end of the audio that was added until now, [END] is when the recording stops. */
    fun add(command: QueueItem, position: Long = 0): Unit = synchronized(lock) {
        if (command != QueueItem.Flush && isOpen && (position > recorded || pending.isNotEmpty())) {
            pending.addLast(Pending(maxOf(position, pending.lastOrNull()?.position ?: 0), command))
        } else {
            // there will be no more audio before the flush, so commands still waiting for it are due
            while (pending.isNotEmpty()) items.addLast(pending.removeFirst().item)
            items.addLast(command)
            if (command == QueueItem.Flush) isOpen = false
        }
        lock.notifyAll()
    }

    /**
     * Waits until there is an item, [wake] was called or [timeoutMs] is over. Null timeout waits forever.
     * [onProcessed] must be called when done with the item.
     */
    fun take(timeoutMs: Long?): QueueItem? = synchronized(lock) {
        if (items.isEmpty() && !woken && timeoutMs != 0L) {
            if (timeoutMs == null) lock.wait() else lock.wait(timeoutMs)
        }
        woken = false
        val item = items.removeFirstOrNull()
        if (item is QueueItem.Audio) waiting -= item.pcm.size
        isProcessing = item != null // in the same step as removing it, so it never looks like there is nothing to do
        item
    }

    fun onProcessed() = synchronized(lock) { isProcessing = false }

    /** Waits until [wake] is called, no matter what is added. */
    fun waitForWake(): Unit = synchronized(lock) {
        while (!woken) lock.wait()
        woken = false
    }

    fun wake() = synchronized(lock) {
        woken = true
        lock.notifyAll()
    }

    /** Overwrites and removes all audio, and makes the reader forget what it already has. */
    fun erase() = synchronized(lock) {
        items.forEach { if (it is QueueItem.Audio) it.pcm.fill(0) }
        items.clear()
        pending.clear()
        waiting = 0
        items.addLast(QueueItem.Reset)
        lock.notifyAll()
    }

    companion object {
        const val END = Long.MAX_VALUE
    }
}
