package com.glassdock.remote

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Phone touchpad.
 *
 * Pointer mode (the TV shows Glass Dock's website viewer): drag moves the TV's pointer, tap
 * clicks, two fingers scroll. Swipe mode (anywhere else): swipe to press the arrows, tap for OK;
 * keep dragging to press the arrow again.
 */
@SuppressLint("ViewConstructor")
class TouchpadView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onTouchpadTouched()
        fun onSwipe(keyCode: Int)
        fun onTap()
        fun onPointerMove(dxDp: Float, dyDp: Float)
        fun onPointerScroll(dxDp: Float, dyDp: Float)
        fun onPointerClick()
    }

    var pointerMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val swipeStepPx = 44 * density
    private val tapSlopPx = 10 * density

    private val padPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B30D1422") }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = Color.parseColor("#22FFFFFF")
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 15 * density
        color = Ui.TEXT
        isFakeBoldText = true
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12.5f * density
        color = Ui.SUBTLE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT }
    private val bounds = RectF()

    private var downX = 0f
    private var downY = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastScrollX = 0f
    private var lastScrollY = 0f
    private var downTime = 0L
    private var moved = false
    private var multiTouch = false
    private var touching = false

    override fun onDraw(canvas: Canvas) {
        bounds.set(density, density, width - density, height - density)
        val radius = 24 * density
        canvas.drawRoundRect(bounds, radius, radius, padPaint)
        canvas.drawRoundRect(bounds, radius, radius, strokePaint)
        val cy = height / 2f
        val title = if (pointerMode) "Pointer mode" else "Swipe mode"
        val hint1 = if (pointerMode) "Drag to move the pointer · tap to click" else "Swipe to move · tap for OK"
        val hint2 = if (pointerMode) "Two fingers to scroll" else "Keep dragging to keep moving"
        canvas.drawText(title, width / 2f, cy - 14 * density, titlePaint)
        canvas.drawText(hint1, width / 2f, cy + 10 * density, hintPaint)
        canvas.drawText(hint2, width / 2f, cy + 28 * density, hintPaint)
        if (touching) canvas.drawCircle(lastX, lastY, 18 * density, dotPaint.apply { alpha = 70 })
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                listener.onTouchpadTouched()
                downX = event.x; downY = event.y
                anchorX = event.x; anchorY = event.y
                lastX = event.x; lastY = event.y
                downTime = event.eventTime
                moved = false
                multiTouch = false
                touching = true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                moved = true
                lastScrollX = focusX(event)
                lastScrollY = focusY(event)
            }

            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > tapSlopPx) moved = true
                if (multiTouch && event.pointerCount >= 2) {
                    val fx = focusX(event)
                    val fy = focusY(event)
                    if (pointerMode) listener.onPointerScroll(-(fx - lastScrollX) / density, -(fy - lastScrollY) / density)
                    lastScrollX = fx
                    lastScrollY = fy
                } else if (!multiTouch) {
                    if (pointerMode) {
                        listener.onPointerMove((event.x - lastX) / density, (event.y - lastY) / density)
                    } else {
                        emitSwipes(event.x, event.y)
                    }
                }
                lastX = event.x
                lastY = event.y
            }

            MotionEvent.ACTION_UP -> {
                touching = false
                val quick = event.eventTime - downTime < 300
                if (!moved && !multiTouch && quick) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (pointerMode) listener.onPointerClick() else listener.onTap()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
            }

            MotionEvent.ACTION_CANCEL -> {
                touching = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        invalidate()
        return true
    }

    private fun emitSwipes(x: Float, y: Float) {
        val dx = x - anchorX
        val dy = y - anchorY
        if (abs(dx) < swipeStepPx && abs(dy) < swipeStepPx) return
        val keyCode = if (abs(dx) > abs(dy)) {
            anchorX += if (dx > 0) swipeStepPx else -swipeStepPx
            anchorY = y
            if (dx > 0) Keys.DPAD_RIGHT else Keys.DPAD_LEFT
        } else {
            anchorY += if (dy > 0) swipeStepPx else -swipeStepPx
            anchorX = x
            if (dy > 0) Keys.DPAD_DOWN else Keys.DPAD_UP
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        listener.onSwipe(keyCode)
    }

    private fun focusX(event: MotionEvent): Float = (0 until event.pointerCount).map { event.getX(it) }.average().toFloat()
    private fun focusY(event: MotionEvent): Float = (0 until event.pointerCount).map { event.getY(it) }.average().toFloat()
}
