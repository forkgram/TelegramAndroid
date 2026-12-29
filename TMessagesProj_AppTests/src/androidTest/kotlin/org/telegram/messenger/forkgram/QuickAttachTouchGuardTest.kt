package org.telegram.messenger.forkgram

import android.view.MotionEvent.*
import org.junit.Assert.*
import org.junit.Test

class QuickAttachTouchGuardTest {
    @Test
    fun singlePointerAndFreshStreamsRemainValid() {
        val guard = QuickAttachTouchGuard()
        assertTrue(guard.accept(ACTION_DOWN, 1, 3))
        assertTrue(guard.active)
        assertTrue(guard.accept(ACTION_MOVE, 1, 3))
        assertTrue(guard.accept(ACTION_UP, 1, 3))
        assertFalse(guard.active)
        assertTrue(guard.accept(ACTION_DOWN, 1, 7))
        assertTrue(guard.accept(ACTION_CANCEL, 1, 7))
        assertFalse(guard.active)
        assertFalse(guard.cancelled)
    }

    @Test
    fun secondPointerCancelsEvenIfOriginalFingerLiftsFirst() {
        val guard = QuickAttachTouchGuard()
        assertTrue(guard.accept(ACTION_DOWN, 1, 3))
        assertFalse(guard.accept(ACTION_POINTER_DOWN, 2, 3))
        assertTrue(guard.cancelled)
        assertFalse(guard.accept(ACTION_POINTER_UP, 2, 3))
        assertFalse(guard.accept(ACTION_MOVE, 1, 7))
        assertFalse(guard.accept(ACTION_UP, 1, 7))
        assertFalse(guard.active)
        assertFalse(guard.cancelled)
        assertTrue(guard.accept(ACTION_DOWN, 1, 9))
        assertTrue(guard.accept(ACTION_UP, 1, 9))
    }

    @Test
    fun secondPointerCancelsEvenIfOriginalFingerRemains() {
        val guard = QuickAttachTouchGuard()
        guard.accept(ACTION_DOWN, 1, 3)
        assertFalse(guard.accept(ACTION_POINTER_DOWN, 2, 3))
        assertFalse(guard.accept(ACTION_POINTER_UP, 2, 3))
        assertFalse(guard.accept(ACTION_MOVE, 1, 3))
        assertFalse(guard.accept(ACTION_UP, 1, 3))
    }

    @Test
    fun malformedOrReassignedPointerStreamFailsClosed() {
        val guard = QuickAttachTouchGuard()
        assertFalse(guard.accept(ACTION_UP, 1, 7))
        assertTrue(guard.accept(ACTION_DOWN, 1, 3))
        assertFalse(guard.accept(ACTION_MOVE, 1, 7))
        assertFalse(guard.accept(ACTION_UP, 1, 7))
        assertTrue(guard.accept(ACTION_DOWN, 1, 3))
        assertFalse(guard.accept(ACTION_POINTER_UP, 1, 3))
        assertFalse(guard.accept(ACTION_CANCEL, 1, 3))
    }

    @Test
    fun hiddenAttachStreamCanBeCancelledBeforeFinalRelease() {
        val guard = QuickAttachTouchGuard()
        guard.accept(ACTION_DOWN, 1, 3)
        guard.cancel()
        assertFalse(guard.accept(ACTION_MOVE, 1, 3))
        assertFalse(guard.accept(ACTION_UP, 1, 3))
        assertTrue(guard.accept(ACTION_DOWN, 1, 3))
        assertTrue(guard.accept(ACTION_UP, 1, 3))
    }

    @Test
    fun onlyEligibleDownStartsAttachGuard() {
        val guard = QuickAttachTouchGuard()
        assertFalse(guard.shouldTrackAttach(ACTION_DOWN, false, false))
        assertFalse(guard.active)
        assertFalse(guard.shouldTrackAttach(ACTION_POINTER_DOWN, false, false))
        assertFalse(guard.shouldTrackAttach(ACTION_MOVE, true, false))
        assertFalse(guard.shouldTrackAttach(ACTION_UP, true, false))
        assertFalse(QuickAttachTouchGuard.shouldCancelAtParent(guard.active, false, ACTION_POINTER_DOWN, 2))

        assertTrue(guard.shouldTrackAttach(ACTION_DOWN, true, false))
        assertTrue(guard.accept(ACTION_DOWN, 1, 3))
        assertTrue(guard.shouldTrackAttach(ACTION_MOVE, false, false))
        assertTrue(guard.shouldTrackAttach(ACTION_POINTER_DOWN, false, false))
        assertFalse(guard.accept(ACTION_POINTER_DOWN, 2, 3))
        assertTrue(guard.shouldTrackAttach(ACTION_UP, false, false))
        assertFalse(guard.accept(ACTION_UP, 1, 7))
        assertFalse(guard.shouldTrackAttach(ACTION_DOWN, false, false))
        assertTrue(guard.shouldTrackAttach(ACTION_CANCEL, false, true))
    }

    @Test
    fun parentOnlyCancelsMultiTouchDuringQuickAttach() {
        for (action in listOf(ACTION_POINTER_DOWN, ACTION_POINTER_UP, ACTION_MOVE)) {
            assertFalse(QuickAttachTouchGuard.shouldCancelAtParent(false, false, action, 2))
            assertTrue(QuickAttachTouchGuard.shouldCancelAtParent(true, false, action, 2))
            assertTrue(QuickAttachTouchGuard.shouldCancelAtParent(false, true, action, 2))
        }
        assertFalse(QuickAttachTouchGuard.shouldCancelAtParent(true, true, ACTION_MOVE, 1))
        assertFalse(QuickAttachTouchGuard.shouldCancelAtParent(true, true, ACTION_UP, 1))
    }
}
