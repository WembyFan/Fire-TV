package com.glassdock.remote

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dadb.AdbStream
import java.util.concurrent.Executors

/**
 * Touchpad link to Glass Dock's website viewer on the TV (see Glass Dock's PointerServer).
 *
 * The viewer listens on a local socket only while it's on screen; this connects to it through
 * the ADB connection. When it isn't reachable the touchpad falls back to swipe gestures that
 * press the D-pad.
 */
object PointerLink {

    private const val DESTINATION = "localabstract:glassdock_pointer"
    private const val RETRY_MS = 1_500L

    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "tv-pointer").apply { isDaemon = true } }
    private val lock = Any()

    @Volatile private var stream: AdbStream? = null
    @Volatile private var lastAttempt = 0L
    private var pendingDx = 0f
    private var pendingDy = 0f
    private var flushQueued = false

    /** True while the TV's website viewer is accepting touchpad input. */
    val isActive: Boolean get() = stream != null

    /** Called on the main thread when [isActive] changes. */
    var onActiveChanged: ((Boolean) -> Unit)? = null

    /** Tries to reach the website viewer, at most every [RETRY_MS]. Cheap to call on every touch. */
    fun probe() {
        if (stream != null || !TvConnection.isConnected) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastAttempt < RETRY_MS) return
        lastAttempt = now
        executor.execute {
            if (stream != null) return@execute
            val opened = TvConnection.openStream(DESTINATION) ?: return@execute
            val greeting = runCatching { opened.source.readUtf8Line() }.getOrNull()
            if (greeting != "ok") {
                runCatching { opened.close() }
                return@execute
            }
            stream = opened
            main.post { onActiveChanged?.invoke(true) }
            Thread({ watch(opened) }, "tv-pointer-watch").apply { isDaemon = true }.start()
        }
    }

    /** Moves the TV pointer by [dx]/[dy] phone dp. Rapid moves are merged into one message. */
    fun move(dx: Float, dy: Float) {
        synchronized(lock) {
            pendingDx += dx
            pendingDy += dy
            if (flushQueued) return
            flushQueued = true
        }
        executor.execute {
            val (x, y) = synchronized(lock) {
                flushQueued = false
                (pendingDx to pendingDy).also { pendingDx = 0f; pendingDy = 0f }
            }
            if (x != 0f || y != 0f) write("m ${"%.1f".format(java.util.Locale.ROOT, x)} ${"%.1f".format(java.util.Locale.ROOT, y)}")
        }
    }

    fun scroll(dx: Float, dy: Float) =
        executor.execute { write("s ${"%.1f".format(java.util.Locale.ROOT, dx)} ${"%.1f".format(java.util.Locale.ROOT, dy)}") }

    fun click() = executor.execute { write("c") }

    private fun write(line: String) {
        val current = stream ?: return
        try {
            current.sink.writeUtf8(line).writeUtf8("\n").flush()
            TvConnection.markUsed()
        } catch (_: Exception) {
            drop(current)
        }
    }

    /** Blocks until the viewer closes the link (it left the screen) or the connection drops. */
    private fun watch(opened: AdbStream) {
        try {
            while (opened.source.readUtf8Line() != null) Unit
        } catch (_: Exception) {
        }
        drop(opened)
    }

    private fun drop(dead: AdbStream) {
        runCatching { dead.close() }
        if (stream === dead) {
            stream = null
            main.post { onActiveChanged?.invoke(false) }
        }
    }
}
