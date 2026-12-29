package org.telegram.messenger.forkgram

import org.junit.Assert.*
import org.junit.Test

class QuickAttachSpoilerGestureTest {
    @Test
    fun ordinarySelectionDoesNotArmAutomatically() {
        val gesture = QuickAttachSpoilerGesture<Any>()
        val entry = Any()
        gesture.select(1, entry)
        assertFalse(gesture.armed)
        assertFalse(gesture.canCommit(1, entry, true))
        assertTrue(gesture.arm(1, entry))
        assertTrue(gesture.canCommit(1, entry, true))
    }

    @Test
    fun offTargetReleaseNeverCommitsSpoiler() {
        val gesture = QuickAttachSpoilerGesture<Any>()
        val entry = Any()
        gesture.select(1, entry)
        assertTrue(gesture.arm(1, entry))
        assertFalse(gesture.canCommit(1, entry, false))
        gesture.select(2, Any())
        assertEquals(1, gesture.index)
        assertTrue(gesture.armed)
        assertFalse(gesture.canCommit(2, entry, true))
        assertTrue(gesture.canCommit(1, entry, true))
    }

    @Test
    fun replacementWhileArmedOrHoveredIsInvalid() {
        for (armed in listOf(false, true)) {
            val gesture = QuickAttachSpoilerGesture<Any>()
            val entry = Any()
            gesture.select(1, entry)
            if (armed) assertTrue(gesture.arm(1, entry))
            gesture.rebind(1, Any())
            assertTrue(gesture.invalid)
            assertFalse(gesture.canCommit(1, entry, true))
            assertFalse(gesture.arm(1, entry))
        }
    }

    @Test
    fun unrelatedGalleryChangesDoNotInvalidateSelection() {
        val gesture = QuickAttachSpoilerGesture<Any>()
        val entry = Any()
        gesture.select(1, entry)
        gesture.rebind(2, Any())
        gesture.rebind(1, entry)
        assertFalse(gesture.invalid)
        assertTrue(gesture.arm(1, entry))
        assertTrue(gesture.canCommit(1, entry, true))
    }

    @Test
    fun missingPhotoAndWrongIdentityCannotArm() {
        val gesture = QuickAttachSpoilerGesture<Any>()
        val entry = Any()
        gesture.select(0, null)
        assertFalse(gesture.arm(0, null))
        gesture.select(1, entry)
        assertFalse(gesture.arm(1, Any()))
        assertFalse(gesture.arm(2, entry))
        assertFalse(gesture.armed)
    }

    @Test
    fun cancellationResetsStateForNextGesture() {
        val gesture = QuickAttachSpoilerGesture<Any>()
        val entry = Any()
        gesture.select(1, entry)
        gesture.arm(1, entry)
        gesture.rebind(1, null)
        gesture.reset()
        assertEquals(-1, gesture.index)
        assertFalse(gesture.armed)
        assertFalse(gesture.invalid)
        val next = Any()
        gesture.select(2, next)
        assertTrue(gesture.arm(2, next))
        assertTrue(gesture.canCommit(2, next, true))
    }
}
