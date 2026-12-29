package org.telegram.messenger.forkgram

import android.view.MotionEvent

class QuickAttachTouchGuard {
    var active = false
        private set
    var cancelled = false
        private set
    private var pointerId = -1

    fun shouldTrackAttach(action: Int, eligibleDown: Boolean, started: Boolean): Boolean =
        if (action == MotionEvent.ACTION_DOWN) eligibleDown else active || cancelled || started

    fun accept(action: Int, pointerCount: Int, firstPointerId: Int): Boolean {
        if (action == MotionEvent.ACTION_DOWN) {
            active = true
            cancelled = false
            pointerId = firstPointerId
        }
        if (!active || isMultiTouch(action, pointerCount) ||
            pointerId < 0 || firstPointerId != pointerId
        ) {
            cancelled = true
        }
        val accepted = !cancelled
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            reset()
        }
        return accepted
    }

    fun reset() {
        active = false
        cancelled = false
        pointerId = -1
    }

    fun cancel() {
        if (active) cancelled = true
    }

    companion object {
        @JvmStatic
        fun isMultiTouch(action: Int, pointerCount: Int): Boolean =
            pointerCount != 1 || action == MotionEvent.ACTION_POINTER_DOWN ||
                action == MotionEvent.ACTION_POINTER_UP

        @JvmStatic
        fun shouldCancelAtParent(
            attachActive: Boolean,
            tapActive: Boolean,
            action: Int,
            pointerCount: Int,
        ): Boolean = (attachActive || tapActive) && isMultiTouch(action, pointerCount)
    }
}
