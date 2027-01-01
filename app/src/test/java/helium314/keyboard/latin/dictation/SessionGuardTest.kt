// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionGuardTest {
    private class Session(override val keepAfterLeavingMs: Long) : PrivateSession {
        override var hasContent = true
        override fun erase() { hasContent = false }
    }

    private var now = 0L
    private var locked = false
    private var scheduled: Long? = null
    private val draft = Session(120_000)
    private val guard = SessionGuard({ now }, { locked }, { scheduled = it }).apply { register(draft) }

    @Test fun lockErasesEverythingButScreenOffDoesNot() {
        val other = Session(900_000).also { guard.register(it) }
        guard.onScreenOff()
        assertTrue(draft.hasContent)
        assertEquals(SessionGuard.LOCK_CHECK_MS, scheduled)
        now += 5000
        locked = true // some time later
        guard.check()
        assertFalse(draft.hasContent)
        assertFalse(other.hasContent)
    }

    @Test fun lockIsNoticedWhenTheScreenIsTurnedOn() {
        guard.onScreenOff()
        locked = true
        guard.onScreenOn()
        assertFalse(draft.hasContent)
    }

    @Test fun lockIsNoticedAfterwardsIfTheDeviceWasSleeping() {
        guard.onScreenOff()
        guard.onUnlocked()
        assertFalse(draft.hasContent)
    }

    @Test fun quickScreenOffAndOnKeepsTheDraft() {
        guard.onScreenOff()
        guard.onScreenOn()
        assertTrue(draft.hasContent)
        assertTrue(guard.onReturned(draft))
    }

    @Test fun nothingIsShownWhileLocked() {
        locked = true
        assertFalse(guard.onReturned(draft))
        assertFalse(draft.hasContent)
    }

    @Test fun draftIsErasedSomeTimeAfterLeaving() {
        guard.onLeft(draft)
        assertEquals(120_000, scheduled)
        now += 60_000
        guard.onLeft(draft) // e.g. field and window are closed one after the other, this does not start again
        assertEquals(60_000, scheduled)
        now += 59_999
        guard.check()
        assertTrue(draft.hasContent)
        now += 1
        guard.check()
        assertFalse(draft.hasContent)
    }

    @Test fun timeWhileSleepingCounts() {
        guard.onLeft(draft)
        now += 500_000 // the scheduled check did not run
        guard.onReturned(draft)
        assertFalse(draft.hasContent)
    }

    @Test fun returningStopsTheTimer() {
        guard.onLeft(draft)
        now += 100_000
        assertTrue(guard.onReturned(draft))
        now += 100_000
        guard.check()
        assertTrue(draft.hasContent)
        guard.onLeft(draft)
        now += 119_000
        guard.check()
        assertTrue(draft.hasContent)
    }

    @Test fun sessionsHaveTheirOwnLimit() {
        val longer = Session(900_000).also { guard.register(it) }
        guard.onLeft(draft)
        guard.onLeft(longer)
        now += 120_000
        scheduled = null
        guard.check()
        assertFalse(draft.hasContent)
        assertTrue(longer.hasContent)
        assertEquals(780_000, scheduled)
        locked = true
        guard.check()
        assertFalse(longer.hasContent)
    }

    @Test fun nothingIsScheduledWithoutContent() {
        draft.hasContent = false
        guard.onLeft(draft)
        guard.onScreenOff()
        assertNull(scheduled)
    }

    @Test fun screenStaysOnWhileListeningUntilTheSilenceLimit() {
        assertTrue(keepsScreenOn(isListening = true, isFinishing = false, quietMs = 0, pauseAfterSilenceMs = 120_000))
        assertTrue(keepsScreenOn(true, false, 29_999, 30_000))
        assertFalse(keepsScreenOn(true, false, 30_000, 30_000))
        assertTrue(keepsScreenOn(true, false, 400_000, 600_000))
    }

    @Test fun screenStaysOnForTwoMinutesIfThereIsNoSilenceLimit() {
        assertTrue(keepsScreenOn(true, false, 119_999, null))
        assertFalse(keepsScreenOn(true, false, 120_000, null))
    }

    @Test fun screenStaysOnWhileFinishing() {
        assertTrue(keepsScreenOn(false, true, 500_000, 120_000))
        assertFalse(keepsScreenOn(false, false, 0, 120_000)) // paused or stopped
    }

    @Test fun textShrinksInStepsAndDoesNotGrowBack() {
        val steps = TextSizeSteps()
        steps.update { true }
        assertEquals(20f, steps.sizeSp)
        steps.update { it < 20 }
        assertEquals(17f, steps.sizeSp)
        steps.update { true }
        assertEquals(17f, steps.sizeSp)
        steps.update { false }
        assertEquals(14f, steps.sizeSp) // the smallest, text scrolls now
        steps.reset()
        assertEquals(20f, steps.sizeSp)
    }
}
