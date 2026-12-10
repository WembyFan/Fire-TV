package com.glassdock.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager

/**
 * Persists Screensaver idle timeout settings and checks whether media/streaming
 * is currently active so the screensaver never interrupts playback.
 */
object ScreensaverPrefs {

    private const val PREFS_NAME = "glassdock_screensaver"
    private const val KEY_TIMEOUT_MS = "idle_timeout_ms"

    const val TIMEOUT_OFF_MS = 0L
    const val DEFAULT_TIMEOUT_MS = 3L * 60L * 1000L

    data class TimeoutOption(val timeoutMs: Long, val label: String)

    val TIMEOUT_OPTIONS = listOf(
        TimeoutOption(60_000L, "1 min"),
        TimeoutOption(180_000L, "3 min"),
        TimeoutOption(300_000L, "5 min"),
        TimeoutOption(600_000L, "10 min"),
        TimeoutOption(900_000L, "15 min"),
        TimeoutOption(1_800_000L, "30 min"),
        TimeoutOption(TIMEOUT_OFF_MS, "Off")
    )

    fun getTimeoutMs(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getLong(KEY_TIMEOUT_MS, DEFAULT_TIMEOUT_MS)
        return raw.coerceAtLeast(0L)
    }

    fun setTimeoutMs(context: Context, timeoutMs: Long) {
        val normalized = timeoutMs.coerceAtLeast(0L)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_TIMEOUT_MS, normalized)
            .apply()
    }

    fun formatTimeoutLabel(timeoutMs: Long): String {
        TIMEOUT_OPTIONS.firstOrNull { it.timeoutMs == timeoutMs }?.let { return it.label }
        if (timeoutMs <= 0L) return "Off"
        val minutes = (timeoutMs / 60_000L).coerceAtLeast(1L)
        return "$minutes min"
    }

    fun isDeviceInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isInteractive
    }

    fun isMediaOrStreamingActive(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        if (am.isMusicActive) return true
        val mode = am.mode
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val activePlayers = runCatching { am.activePlaybackConfigurations }.getOrNull().orEmpty()
            if (activePlayers.any { isMediaUsage(it.audioAttributes.usage) }) {
                return true
            }
        }
        return false
    }

    internal fun isMediaUsage(usage: Int): Boolean {
        return usage == AudioAttributes.USAGE_MEDIA ||
            usage == AudioAttributes.USAGE_GAME ||
            usage == AudioAttributes.USAGE_UNKNOWN
    }
}
