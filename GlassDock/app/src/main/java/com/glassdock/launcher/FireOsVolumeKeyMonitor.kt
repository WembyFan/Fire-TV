package com.glassdock.launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-polling fallback monitor for Fire OS 8 devices where FireTVKeyPolicyManager
 * intercepts KEYCODE_VOLUME_UP (24) and KEYCODE_VOLUME_DOWN (25) before AccessibilityService.onKeyEvent.
 *
 * Activates only when android.permission.READ_LOGS has been granted by the user via ADB
 * (`adb shell pm grant com.glassdock.launcher android.permission.READ_LOGS`).
 */
class FireOsVolumeKeyMonitor(
    private val context: Context,
    private val onVolumeKey: (action: Int, keyCode: Int, repeatCount: Int) -> Unit
) {

    private val running = AtomicBoolean(false)

    @Volatile
    private var activeProcess: Process? = null
    private var readerThread: Thread? = null

    fun startIfPermitted(): Boolean {
        if (!hasReadLogsPermission(context)) return false
        if (!running.compareAndSet(false, true)) return true

        val thread = Thread(::runLoop, "glassdock-volume-monitor").apply {
            isDaemon = true
        }
        readerThread = thread
        thread.start()
        return true
    }

    fun stop() {
        running.set(false)
        runCatching { activeProcess?.destroy() }
        activeProcess = null
        readerThread?.interrupt()
        readerThread = null
    }

    private fun runLoop() {
        val heldKeys = mutableSetOf<Int>()
        while (running.get()) {
            var process: Process? = null
            try {
                val startTimestamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                process = ProcessBuilder(
                    "logcat",
                    "-b", "main",
                    "-T", startTimestamp,
                    "-v", "raw",
                    "-s", "$LOGCAT_TAG:I"
                ).redirectErrorStream(true).start()
                activeProcess = process

                process.inputStream.bufferedReader().use { reader ->
                    while (running.get()) {
                        val line = reader.readLine() ?: break
                        val parsed = parseVolumeKeyLine(line) ?: continue
                        val (action, keyCode) = parsed
                        val repeatCount = when (action) {
                            KeyEvent.ACTION_DOWN -> if (heldKeys.add(keyCode)) 0 else 1
                            KeyEvent.ACTION_UP -> {
                                heldKeys.remove(keyCode)
                                0
                            }
                            else -> 0
                        }
                        onVolumeKey(action, keyCode, repeatCount)
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "Volume key monitor stopped: ${e.message}")
                }
            } finally {
                heldKeys.clear()
                runCatching { process?.destroy() }
                if (activeProcess === process) {
                    activeProcess = null
                }
            }

            if (running.get()) {
                try {
                    Thread.sleep(RESTART_BACKOFF_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    companion object {
        private const val TAG = "GlassDockVolMonitor"
        private const val LOGCAT_TAG = "com_amazon_devicecont.."
        private const val RESTART_BACKOFF_MS = 2_000L

        private val LINE_REGEX = Regex(
            """Received Key name:\s*(VOLUME_UP|VOLUME_DOWN),\s*code:\s*(\d+),\s*action:\s*([01])"""
        )

        fun hasReadLogsPermission(context: Context): Boolean {
            return context.checkSelfPermission(Manifest.permission.READ_LOGS) ==
                PackageManager.PERMISSION_GRANTED
        }

        internal fun parseVolumeKeyLine(line: String): Pair<Int, Int>? {
            val match = LINE_REGEX.find(line) ?: return null
            val code = match.groupValues[2].toIntOrNull() ?: return null
            val action = match.groupValues[3].toIntOrNull() ?: return null
            if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
                return null
            }
            if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
                return null
            }
            return action to code
        }
    }
}
