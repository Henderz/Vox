// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

/** Something private that must not stay in memory for long. */
internal interface PrivateSession {
    val hasContent: Boolean
    /** How long the content is kept after it was left. */
    val keepAfterLeavingMs: Long
    /** Removes everything and cancels work in progress. */
    fun erase()
}

/** Erases all sessions when the device is locked, and each of them some time after it was left. */
internal class SessionGuard(
    /** must also count while the device is sleeping */
    private val clock: () -> Long,
    private val isLocked: () -> Boolean,
    /** calls [check] after this time, replaces an earlier call that is still waiting */
    private val scheduleCheck: (Long) -> Unit,
) {
    private class Entry(val session: PrivateSession) {
        var leftAt: Long? = null
    }

    private val entries = mutableListOf<Entry>()
    private var isScreenOff = false

    fun register(session: PrivateSession) {
        entries.add(Entry(session))
    }

    fun onLeft(session: PrivateSession) {
        val entry = entries.first { it.session === session }
        if (entry.leftAt == null) entry.leftAt = clock()
        check()
    }

    /** Returns false if the session must not be shown now. Old content is already erased then. */
    fun onReturned(session: PrivateSession): Boolean {
        check()
        if (isLocked()) return false
        entries.first { it.session === session }.leftAt = null
        return true
    }

    /** There is no message when the device gets locked, which may be some time after the screen was turned off. */
    fun onScreenOff() {
        isScreenOff = true
        check()
    }

    fun onScreenOn() {
        isScreenOff = false
        check()
    }

    /** The device was unlocked, so it was locked before, even if we didn't notice because it was sleeping. */
    fun onUnlocked() {
        isScreenOff = false
        eraseAll()
    }

    fun check() {
        if (isLocked()) return eraseAll()
        val now = clock()
        var next: Long? = null
        for (entry in entries) {
            if (!entry.session.hasContent) continue
            val leftAt = entry.leftAt
            if (leftAt != null) {
                val remaining = leftAt + entry.session.keepAfterLeavingMs - now
                if (remaining <= 0) {
                    entry.session.erase()
                    continue
                }
                next = minOf(next ?: remaining, remaining)
            }
            if (isScreenOff) next = minOf(next ?: LOCK_CHECK_MS, LOCK_CHECK_MS)
        }
        next?.let(scheduleCheck)
    }

    private fun eraseAll() = entries.forEach { if (it.session.hasContent) it.session.erase() }

    companion object {
        const val LOCK_CHECK_MS = 1000L
    }
}

/** Whether the screen must stay on while the pad is open. */
internal fun keepsScreenOn(isListening: Boolean, isFinishing: Boolean, quietMs: Long, pauseAfterSilenceMs: Long?) =
    isFinishing || isListening && quietMs < (pauseAfterSilenceMs ?: MAX_QUIET_SCREEN_ON_MS)

internal const val MAX_QUIET_SCREEN_ON_MS = 120_000L

/** The text gets smaller when it doesn't fit, but never larger again until [reset]. */
internal class TextSizeSteps {
    var index = 0
        private set
    val sizeSp get() = SIZES_SP[index]

    fun update(fits: (Float) -> Boolean) {
        while (index < SIZES_SP.lastIndex && !fits(SIZES_SP[index])) index++
    }

    fun reset() {
        index = 0
    }

    companion object {
        val SIZES_SP = listOf(20f, 17f, 14f)
    }
}
