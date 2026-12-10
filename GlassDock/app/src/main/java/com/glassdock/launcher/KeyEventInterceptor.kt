package com.glassdock.launcher

import android.view.KeyEvent

/**
 * Pure, testable state machine for Single Press and Long Press remote key interception.
 */
class KeyEventInterceptor(
    private val scheduler: DelayScheduler,
    private val longPressTimeoutMs: Long = DEFAULT_LONG_PRESS_TIMEOUT_MS,
    private val onTrigger: (KeyWebhookMapping) -> Unit
) {

    interface DelayScheduler {
        fun schedule(delayMs: Long, action: () -> Unit): Cancellable
    }

    interface Cancellable {
        fun cancel()
    }

    private val pendingLongPress = mutableMapOf<Int, Cancellable>()
    private val longPressTriggered = mutableSetOf<Int>()
    private val consumedDownKeys = mutableSetOf<Int>()

    fun handleKeyEvent(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        isCanceled: Boolean,
        mappings: List<KeyWebhookMapping>
    ): Boolean {
        if (keyCode == KeyEvent.KEYCODE_HOME || keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            return false
        }

        val singlePress = mappings.firstOrNull { it.triggerMode == TriggerMode.SINGLE_PRESS }
        val longPress = mappings.firstOrNull { it.triggerMode == TriggerMode.LONG_PRESS }

        if (singlePress == null && longPress == null) {
            if (action == KeyEvent.ACTION_UP) {
                cancelPending(keyCode)
                val wasTriggered = longPressTriggered.remove(keyCode)
                val wasConsumedDown = consumedDownKeys.remove(keyCode)
                return wasTriggered || wasConsumedDown
            }
            return false
        }

        return when (action) {
            KeyEvent.ACTION_DOWN -> handleKeyDown(keyCode, repeatCount, singlePress, longPress)
            KeyEvent.ACTION_UP -> handleKeyUp(keyCode, isCanceled, singlePress, longPress)
            else -> false
        }
    }

    fun reset() {
        pendingLongPress.values.forEach { it.cancel() }
        pendingLongPress.clear()
        longPressTriggered.clear()
        consumedDownKeys.clear()
    }

    private fun handleKeyDown(
        keyCode: Int,
        repeatCount: Int,
        singlePress: KeyWebhookMapping?,
        longPress: KeyWebhookMapping?
    ): Boolean {
        if (singlePress != null && longPress == null) {
            if (repeatCount == 0) {
                consumedDownKeys.add(keyCode)
                onTrigger(singlePress)
            }
            return true
        }

        if (singlePress == null && longPress != null) {
            if (repeatCount == 0) {
                cancelPending(keyCode)
                longPressTriggered.remove(keyCode)
                scheduleLongPress(keyCode, longPress)
                return false
            }
            return pendingLongPress.containsKey(keyCode) || longPressTriggered.contains(keyCode)
        }

        // Both SINGLE_PRESS and LONG_PRESS mapped on the same keyCode
        val activeLongPress = longPress ?: return false
        if (repeatCount == 0) {
            cancelPending(keyCode)
            longPressTriggered.remove(keyCode)
            consumedDownKeys.add(keyCode)
            scheduleLongPress(keyCode, activeLongPress)
        }
        return true
    }

    private fun handleKeyUp(
        keyCode: Int,
        isCanceled: Boolean,
        singlePress: KeyWebhookMapping?,
        longPress: KeyWebhookMapping?
    ): Boolean {
        cancelPending(keyCode)
        val triggeredLong = longPressTriggered.remove(keyCode)
        val hadConsumedDown = consumedDownKeys.remove(keyCode)

        if (isCanceled) {
            return triggeredLong || hadConsumedDown
        }

        if (singlePress != null && longPress != null) {
            if (!triggeredLong && hadConsumedDown) {
                onTrigger(singlePress)
            }
            return true
        }

        if (singlePress != null) {
            return true
        }

        return triggeredLong
    }

    private fun scheduleLongPress(keyCode: Int, mapping: KeyWebhookMapping) {
        val task = scheduler.schedule(longPressTimeoutMs) {
            pendingLongPress.remove(keyCode)
            longPressTriggered.add(keyCode)
            onTrigger(mapping)
        }
        pendingLongPress[keyCode] = task
    }

    private fun cancelPending(keyCode: Int) {
        pendingLongPress.remove(keyCode)?.cancel()
    }

    companion object {
        const val DEFAULT_LONG_PRESS_TIMEOUT_MS = 450L
    }
}
