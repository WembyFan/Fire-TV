package com.glassdock.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dadb.AdbKeyPair
import dadb.AdbShellResponse
import dadb.AdbShellStream
import dadb.AdbStream
import dadb.Dadb
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Connection status shown in the app. */
sealed class TvState {
    data object Disconnected : TvState()
    data class Connecting(val host: String) : TvState()
    data class Connected(val host: String, val model: String, val hasGlassDock: Boolean) : TvState()
    data class Failed(val host: String, val reason: String) : TvState()
}

/**
 * The single ADB-over-Wi-Fi connection to the Fire TV.
 *
 * Remote keys and typing go through one long-lived shell so presses are written immediately
 * without waiting for the previous one to finish. Everything else (links, setup) uses one-shot
 * shell commands on the same connection.
 */
object TvConnection {

    private const val PREFS = "glass_remote"
    private const val KEY_HOST = "host"
    private const val KEY_PORT = "port"

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "tv-adb").apply { isDaemon = true } }
    private val listeners = CopyOnWriteArraySet<(TvState) -> Unit>()

    @Volatile private var dadb: Dadb? = null
    @Volatile private var keyShell: AdbShellStream? = null
    @Volatile private var inputCmd = "input"

    @Volatile
    var state: TvState = TvState.Disconnected
        private set

    /** When the TV was last controlled (elapsedRealtime); the notification hides after a quiet spell. */
    @Volatile
    var lastUsedAt: Long = 0L
        private set

    fun markUsed() {
        lastUsedAt = SystemClock.elapsedRealtime()
    }

    fun addListener(listener: (TvState) -> Unit) {
        listeners += listener
        main.post { listener(state) }
    }

    fun removeListener(listener: (TvState) -> Unit) {
        listeners -= listener
    }

    fun savedHost(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val host = prefs.getString(KEY_HOST, null) ?: return null
        val port = prefs.getInt(KEY_PORT, 5555)
        return if (port == 5555) host else "$host:$port"
    }

    val isConnected: Boolean get() = state is TvState.Connected

    /** Connects (or reconnects) to [rawHost]; [onDone] runs on the main thread. */
    fun connect(context: Context, rawHost: String, onDone: ((Boolean) -> Unit)? = null) {
        val parsed = Commands.parseHost(rawHost)
        if (parsed == null) {
            setState(TvState.Failed(rawHost, "Enter the TV's IP address, e.g. 192.168.1.50"))
            onDone?.let { main.post { it(false) } }
            return
        }
        val (host, port) = parsed
        val appContext = context.applicationContext
        setState(TvState.Connecting(host))
        worker.execute {
            closeQuietly()
            markUsed()
            val ok = try {
                val connection = Dadb.create(host, port, keyPair(appContext), 4_000, 60_000)
                // First contact: the TV shows "Allow USB debugging?" and this waits for it.
                val model = connection.shell("getprop ro.product.model").output.trim()
                val hasGlassDock = connection.shell("pm path ${Commands.GLASSDOCK_PACKAGE}").exitCode == 0
                inputCmd = detectInputCommand(connection)
                dadb = connection
                appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_HOST, host).putInt(KEY_PORT, port).apply()
                setState(TvState.Connected(host, model.ifBlank { "Fire TV" }, hasGlassDock))
                true
            } catch (e: Exception) {
                closeQuietly()
                setState(TvState.Failed(host, friendlyError(e)))
                false
            }
            onDone?.let { main.post { it(ok) } }
        }
    }

    /** Reconnects to the last TV if we aren't connected; no-op otherwise. */
    fun ensureConnected(context: Context, onDone: (Boolean) -> Unit) {
        if (isConnected) {
            onDone(true)
            return
        }
        val host = savedHost(context)
        if (host == null) {
            onDone(false)
            return
        }
        connect(context, host, onDone)
    }

    fun disconnect() {
        worker.execute {
            closeQuietly()
            setState(TvState.Disconnected)
        }
    }

    // ------------------------------------------------------------------ remote & keyboard

    fun pressKey(keyCode: Int, longPress: Boolean = false) =
        writeToKeyShell(listOf(Commands.keyCommand(inputCmd, keyCode, longPress)))

    fun typeText(text: String) = writeToKeyShell(Commands.typeTextCommands(inputCmd, text))

    fun deleteChars(count: Int) {
        Commands.deleteCommand(inputCmd, count)?.let { writeToKeyShell(listOf(it)) }
    }

    private fun writeToKeyShell(commands: List<String>) {
        if (commands.isEmpty()) return
        markUsed()
        worker.execute {
            val payload = commands.joinToString("\n", postfix = "\n")
            for (attempt in 0..1) {
                try {
                    val shell = keyShell ?: openKeyShell() ?: return@execute
                    shell.write(payload)
                    return@execute
                } catch (_: Exception) {
                    // Stale stream (TV slept, Wi-Fi blip): drop it and retry once on a fresh one.
                    runCatching { keyShell?.close() }
                    keyShell = null
                    if (attempt == 1) markLost()
                }
            }
        }
    }

    private fun openKeyShell(): AdbShellStream? {
        val connection = dadb ?: return null
        val shell = connection.openShell("")
        keyShell = shell
        // Drain output so the stream never backs up; exits when the stream closes.
        Thread({
            try {
                while (shell.read() !is dadb.AdbShellPacket.Exit) Unit
            } catch (_: Exception) {
            }
            if (keyShell === shell) keyShell = null
        }, "tv-keyshell-drain").apply { isDaemon = true }.start()
        return shell
    }

    // ------------------------------------------------------------------ one-shot commands

    /** Runs [command] on the worker thread; [onResult] gets output or an error on the main thread. */
    fun run(command: String, onResult: (Result<AdbShellResponse>) -> Unit) {
        markUsed()
        worker.execute {
            val result = runBlocking(command)
            main.post { onResult(result) }
        }
    }

    /** For the setup runner, which is already on a background thread. */
    fun runBlocking(command: String): Result<AdbShellResponse> {
        val connection = dadb ?: return Result.failure(IllegalStateException("Not connected to a TV"))
        return runCatching { connection.shell(command) }.onFailure { markLost() }
    }

    fun installBlocking(apk: File, vararg options: String): Result<Unit> {
        val connection = dadb ?: return Result.failure(IllegalStateException("Not connected to a TV"))
        return runCatching {
            val result = connection.install(apk, *options)
            if (result is dadb.InstallResult.Failure) error(result.reason)
        }.onSuccess {
            // Glass Dock is now on the TV: update the status line and unlock pinning.
            val current = state
            if (current is TvState.Connected && !current.hasGlassDock) {
                setState(current.copy(hasGlassDock = true))
            }
        }
    }

    /** Copies [file] to [remotePath] on the TV. Background thread only. */
    fun pushBlocking(file: File, remotePath: String): Result<Unit> {
        val connection = dadb ?: return Result.failure(IllegalStateException("Not connected to a TV"))
        return runCatching { connection.push(file, remotePath, 420 /* 0644 */, System.currentTimeMillis()) }.map { }
    }

    /**
     * Opens a raw ADB stream (e.g. "localabstract:name") on the current connection, or null if
     * the TV refused it. Background thread only.
     */
    fun openStream(destination: String): AdbStream? {
        val connection = dadb ?: return null
        return runCatching { connection.open(destination) }.getOrNull()
    }

    /** The TV reboots during setup; forget the connection without reporting an error. */
    fun forgetAfterReboot() {
        worker.execute {
            closeQuietly()
            setState(TvState.Disconnected)
        }
    }

    // ------------------------------------------------------------------ discovery

    /** Scans the phone's Wi-Fi subnet for devices with ADB (port 5555) open. Background thread only. */
    fun scanForTvs(context: Context): List<String> {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val network = cm.activeNetwork ?: return emptyList()
        val caps = cm.getNetworkCapabilities(network)
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true &&
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) != true
        ) {
            return emptyList()
        }
        val address = cm.getLinkProperties(network)?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }?.address as? Inet4Address ?: return emptyList()
        val bytes = address.address
        val prefix = "${bytes[0].toInt() and 0xff}.${bytes[1].toInt() and 0xff}.${bytes[2].toInt() and 0xff}"
        val own = bytes[3].toInt() and 0xff

        val pool = Executors.newFixedThreadPool(48)
        val found = java.util.Collections.synchronizedList(mutableListOf<Int>())
        for (last in 1..254) {
            if (last == own) continue
            pool.execute {
                runCatching {
                    Socket().use { it.connect(InetSocketAddress("$prefix.$last", 5555), 350) }
                    found += last
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(15, TimeUnit.SECONDS)
        return found.sorted().map { "$prefix.$it" }
    }

    // ------------------------------------------------------------------ internals

    private fun detectInputCommand(connection: Dadb): String {
        // `cmd input` skips starting a Java process per key (much snappier) where it's supported.
        val probe = runCatching { connection.shell("cmd input keyevent 0") }.getOrNull()
        val text = probe?.allOutput.orEmpty()
        val works = probe != null && probe.exitCode == 0 &&
            !text.contains("Can't find service", ignoreCase = true) &&
            !text.contains("No shell command", ignoreCase = true) &&
            !text.contains("Unknown", ignoreCase = true)
        return if (works) "cmd input" else "input"
    }

    private fun keyPair(context: Context): AdbKeyPair {
        val dir = File(context.filesDir, "adb").apply { mkdirs() }
        val privateKey = File(dir, "adbkey")
        val publicKey = File(dir, "adbkey.pub")
        if (!privateKey.exists() || !publicKey.exists()) AdbKeyPair.generate(privateKey, publicKey)
        return AdbKeyPair.read(privateKey, publicKey)
    }

    private fun markLost() {
        val current = state
        if (current is TvState.Connected) {
            closeQuietly()
            setState(TvState.Failed(current.host, "Lost connection to the TV. Tap Connect to retry."))
        }
    }

    private fun closeQuietly() {
        runCatching { keyShell?.close() }
        keyShell = null
        runCatching { dadb?.close() }
        dadb = null
    }

    private fun setState(newState: TvState) {
        state = newState
        main.post { listeners.forEach { it(newState) } }
    }

    private fun friendlyError(e: Exception): String {
        val msg = (e.message ?: e.javaClass.simpleName)
        return when {
            msg.contains("ECONNREFUSED", true) || msg.contains("refused", true) ->
                "The TV refused the connection. Is ADB Debugging on in Developer Options?"
            msg.contains("timed out", true) || msg.contains("timeout", true) ->
                "No answer. Check the IP address, that the TV is on, and accept the prompt on the TV."
            msg.contains("EHOSTUNREACH", true) || msg.contains("unreachable", true) ->
                "Can't reach that address. Is your phone on the same Wi-Fi as the TV?"
            msg.contains("auth", true) ->
                "The TV didn't allow this phone. Accept the prompt on the TV (tick Always allow)."
            else -> msg
        }
    }
}
