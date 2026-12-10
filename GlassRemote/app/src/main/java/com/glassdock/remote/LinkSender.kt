package com.glassdock.remote

import android.content.Context
import android.widget.Toast

/**
 * Sends a link to the TV. YouTube, Netflix and Disney+ links open in their apps; anything else
 * opens in Glass Dock's website viewer. "Pin" always adds a website tile to Glass Dock's Home.
 */
object LinkSender {

    fun send(context: Context, url: String, pin: Boolean, title: String?, onDone: (Boolean) -> Unit) {
        val app = context.applicationContext
        fun toast(message: String) = Toast.makeText(app, message, Toast.LENGTH_LONG).show()

        TvConnection.ensureConnected(app) { connected ->
            if (!connected || TvConnection.state !is TvState.Connected) {
                toast("Couldn't reach your TV. Open Glass Remote and connect first.")
                onDone(false)
                return@ensureConnected
            }
            val smart = if (pin) null else Commands.smartLink(url)
            if (smart == null) {
                sendToWebsiteViewer(app, url, pin, title, onDone)
                return@ensureConnected
            }
            TvConnection.run(smart.script) { result ->
                val output = result.getOrNull()?.allOutput.orEmpty()
                when {
                    result.isFailure -> {
                        toast("The TV couldn't open that link")
                        onDone(false)
                    }
                    // The app isn't on this TV: show the page in the website viewer instead.
                    output.contains(Commands.NO_APP_MARKER) -> sendToWebsiteViewer(app, url, pin = false, title, onDone)
                    output.contains(Commands.OPENED_APP_MARKER) -> {
                        toast("Opened ${smart.appName} on your TV, but it didn't take the link — find it there")
                        onDone(true)
                    }
                    else -> {
                        toast("Opening in ${smart.appName} on your TV")
                        onDone(true)
                    }
                }
            }
        }
    }

    private fun sendToWebsiteViewer(app: Context, url: String, pin: Boolean, title: String?, onDone: (Boolean) -> Unit) {
        val state = TvConnection.state
        if (state is TvState.Connected && state.hasGlassDock) {
            runOnTv(app, Commands.glassDockLinkCommand(url, pin, title), pin, onDone)
            return
        }
        // The status may be stale (e.g. Glass Dock was installed from a PC): ask the TV.
        TvConnection.run("pm path ${Commands.GLASSDOCK_PACKAGE}") { probe ->
            val hasGlassDock = probe.getOrNull()?.exitCode == 0
            when {
                hasGlassDock -> runOnTv(app, Commands.glassDockLinkCommand(url, pin, title), pin, onDone)
                pin -> {
                    Toast.makeText(app, "Pinning needs Glass Dock on the TV — install it from the Setup tab.", Toast.LENGTH_LONG).show()
                    onDone(false)
                }
                else -> runOnTv(app, Commands.genericOpenCommand(url), pin, onDone)
            }
        }
    }

    private fun runOnTv(app: Context, command: String, pin: Boolean, onDone: (Boolean) -> Unit) {
        TvConnection.run(command) { result ->
            val output = result.getOrNull()?.allOutput.orEmpty()
            val ok = result.isSuccess && !output.contains("Error", ignoreCase = true)
            val message = when {
                !ok -> "The TV couldn't open that link" +
                    (output.lineSequence().firstOrNull { it.contains("Error") }?.let { ": $it" } ?: "")
                pin -> "Pinned to your TV's Home screen"
                else -> "Opening on your TV"
            }
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            onDone(ok)
        }
    }
}
