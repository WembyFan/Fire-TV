package com.glassdock.launcher

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.Looper

/**
 * Lets the Glass Remote phone app drive the website viewer's pointer like a touchpad.
 *
 * Listens on the abstract local socket [SOCKET_NAME] while the viewer is on screen. The phone
 * reaches it through its ADB connection (`localabstract:glassdock_pointer`), and only the ADB
 * shell user is accepted, so other apps on the TV can't use it. One command per line:
 *
 *   m <dx> <dy>   move the pointer by dx/dy (phone dp; scaled here)
 *   s <dx> <dy>   scroll the page under the pointer
 *   c             click
 *
 * The server answers "ok" when a client connects so the phone knows it reached the viewer.
 */
class PointerServer(private val listener: Listener) {

    interface Listener {
        fun onPointerMove(dx: Float, dy: Float)
        fun onPointerScroll(dx: Float, dy: Float)
        fun onPointerClick()
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var server: LocalServerSocket? = null
    @Volatile private var client: LocalSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        val socket = runCatching { LocalServerSocket(SOCKET_NAME) }.getOrNull() ?: return
        server = socket
        running = true
        Thread({ acceptLoop(socket) }, "glassdock-pointer").apply { isDaemon = true }.start()
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { client?.shutdownInput() }
        runCatching { client?.close() }
        client = null
        // accept() doesn't wake up on close(): poke it with a throwaway connection first.
        runCatching { LocalSocket().use { it.connect(LocalSocketAddress(SOCKET_NAME)) } }
        runCatching { server?.close() }
        server = null
    }

    private fun acceptLoop(socket: LocalServerSocket) {
        while (running) {
            val incoming = runCatching { socket.accept() }.getOrNull() ?: break
            if (!running) {
                runCatching { incoming.close() }
                break
            }
            val uid = runCatching { incoming.peerCredentials.uid }.getOrDefault(-1)
            if (uid != SHELL_UID && uid != ROOT_UID) {
                runCatching { incoming.close() }
                continue
            }
            // The newest connection wins (e.g. the phone reconnected after a Wi-Fi blip).
            val previous = client
            client = incoming
            runCatching { previous?.shutdownInput() }
            runCatching { previous?.close() }
            Thread({ serve(incoming) }, "glassdock-pointer-client").apply { isDaemon = true }.start()
        }
    }

    private fun serve(socket: LocalSocket) {
        runCatching {
            socket.outputStream.write("ok\n".toByteArray())
            socket.outputStream.flush()
            socket.inputStream.bufferedReader().forEachLine { line -> handle(line.trim()) }
        }
        runCatching { socket.close() }
        if (client === socket) client = null
    }

    private fun handle(line: String) {
        val parts = line.split(' ')
        when (parts.firstOrNull()) {
            "m" -> {
                val dx = parts.getOrNull(1)?.toFloatOrNull() ?: return
                val dy = parts.getOrNull(2)?.toFloatOrNull() ?: return
                main.post { listener.onPointerMove(dx, dy) }
            }
            "s" -> {
                val dx = parts.getOrNull(1)?.toFloatOrNull() ?: return
                val dy = parts.getOrNull(2)?.toFloatOrNull() ?: return
                main.post { listener.onPointerScroll(dx, dy) }
            }
            "c" -> main.post { listener.onPointerClick() }
        }
    }

    companion object {
        const val SOCKET_NAME = "glassdock_pointer"
        private const val SHELL_UID = 2000
        private const val ROOT_UID = 0
    }
}
