// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

/** Measurements of this phone: only numbers, only in memory. */
class DictationStats {
    class Times(val count: Int, val averageMs: Long, val longestMs: Long)

    private class Sum {
        var count = 0
        var total = 0L
        var longest = 0L
        fun add(ms: Long) { count++; total += ms; longest = maxOf(longest, ms) }
        fun get() = if (count == 0) null else Times(count, total / count, longest)
    }

    private var short = Sum()
    private var long = Sum()
    private var clean = Sum()

    var loadMs: Long? = null
        @Synchronized get
        @Synchronized set
    var cleanupLoadMs: Long? = null
        @Synchronized get
        @Synchronized set
    /** How often the cleanup model did not work or needed too long. */
    var failedCleanups = 0
        @Synchronized get
        private set
    /** Updates that were left out because a transcription took longer than the update interval. */
    var skippedUpdates = 0L
        @Synchronized get
        private set
    /** Highest measured memory use of the whole keyboard, in MB. */
    var peakMemoryMb = 0
        @Synchronized get
        private set
    /** The part of it that Android can't reclaim, in MB. */
    var peakUnreclaimableMb = 0
        @Synchronized get
        private set

    /** Transcriptions of up to 3 seconds. */
    val shortPhrases @Synchronized get() = short.get()
    /** Transcriptions of 6 seconds and more. */
    val longPhrases @Synchronized get() = long.get()

    val cleanups @Synchronized get() = clean.get()

    @Synchronized fun addCleanup(durationMs: Long, hasWorked: Boolean) {
        clean.add(durationMs)
        if (!hasWorked) failedCleanups++
    }

    /** [updateIntervalMs] is null if it was not a live update. */
    @Synchronized fun addTranscription(audioMs: Int, durationMs: Long, updateIntervalMs: Int?) {
        if (audioMs <= 3000) short.add(durationMs)
        else if (audioMs >= 6000) long.add(durationMs)
        if (updateIntervalMs != null) skippedUpdates += durationMs / updateIntervalMs
    }

    @Synchronized fun addMemory(totalMb: Int, unreclaimableMb: Int) {
        peakMemoryMb = maxOf(peakMemoryMb, totalMb)
        peakUnreclaimableMb = maxOf(peakUnreclaimableMb, unreclaimableMb)
    }

    @Synchronized fun clear() {
        short = Sum()
        long = Sum()
        clean = Sum()
        loadMs = null
        cleanupLoadMs = null
        failedCleanups = 0
        skippedUpdates = 0
        peakMemoryMb = 0
        peakUnreclaimableMb = 0
    }
}
