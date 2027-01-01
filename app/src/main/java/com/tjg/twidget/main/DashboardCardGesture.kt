package com.tjg.twidget.main

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.tjg.twidget.ui.TwidgetHaptics

/** A stationary hold opens actions; moving after the hold picks up the same live card. */
internal class DashboardCardGesture(
    private val owner: ViewGroup,
    private val canStart: (MotionEvent) -> Boolean,
    private val onHold: () -> Unit,
    private val onDrag: () -> Boolean,
    private val onRelease: () -> Unit,
    private val onCancel: () -> Unit,
) {
    private val slop = ViewConfiguration.get(owner.context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var pending = false
    private var held = false
    private var consume = false
    private var cancelRamp: (() -> Unit)? = null
    private val hold = Runnable {
        if (!pending || !owner.isAttachedToWindow) return@Runnable
        finishPendingHold()
        held = true
        consume = true
        cancelPress(owner)
        owner.parent?.requestDisallowInterceptTouchEvent(true)
        onHold()
    }
    private fun cancelPress(view: View) {
        view.cancelLongPress()
        view.isPressed = false
        if (view is ViewGroup) for (index in 0 until view.childCount) cancelPress(view.getChildAt(index))
    }
    fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                    // Use the non-drag action immediately. Swallow the whole click, including
                    // over edit controls, so release can't follow a link or remove a card.
                    consume = true
                    if (canStart(event)) owner.performLongClick()
                    return true
                }
                downX = event.rawX; downY = event.rawY
                pending = canStart(event)
                if (pending) {
                    val timeout = ViewConfiguration.getLongPressTimeout().toLong()
                    cancelRamp = TwidgetHaptics.startHoldRamp(owner, timeout, expressiveOnly = true)
                    owner.postDelayed(hold, timeout)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (dx * dx + dy * dy > slop * slop) {
                    finishPendingHold()
                    if (held) {
                        held = false
                        onCancel() // The menu never follows a moving card.
                        owner.parent?.requestDisallowInterceptTouchEvent(false)
                        onDrag()
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                finishPendingHold()
                if (held) {
                    held = false
                    owner.parent?.requestDisallowInterceptTouchEvent(false)
                    onRelease()
                }
                val result = consume
                consume = false
                return result
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val result = consume
                if (!startDragFromHold()) cancel()
                return result
            }
            MotionEvent.ACTION_CANCEL -> {
                val result = consume
                cancel()
                return result
            }
        }
        return consume
    }
    fun startDragFromHold(): Boolean {
        if (!held) return false
        held = false
        onCancel()
        owner.parent?.requestDisallowInterceptTouchEvent(false)
        return onDrag()
    }
    private fun finishPendingHold() {
        owner.removeCallbacks(hold)
        pending = false
        cancelRamp?.invoke()
        cancelRamp = null
    }

    fun cancel() {
        finishPendingHold()
        if (held) {
            held = false
            owner.parent?.requestDisallowInterceptTouchEvent(false)
            onCancel()
        }
        consume = false
    }
}
