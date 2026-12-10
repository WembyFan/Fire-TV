package com.glassdock.remote

import java.net.URI

/** Android key codes used by the remote (android.view.KeyEvent values). */
object Keys {
    const val HOME = 3
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val ENTER = 66
    const val DEL = 67
    const val MENU = 82
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val VOLUME_MUTE = 164
    const val SLEEP = 223
    const val WAKEUP = 224
}

/** A link that opens in a TV app (YouTube, Netflix, Disney+) instead of the website viewer. */
data class SmartLink(val appName: String, val script: String)

/** Builds the shell commands sent to the Fire TV. Pure functions, unit tested. */
object Commands {

    /** Printed by [SmartLink] scripts: the app isn't on the TV, so use the website viewer. */
    const val NO_APP_MARKER = "GR_NO_APP"
    /** Printed when the app is there but didn't accept the link, so it was opened at its home. */
    const val OPENED_APP_MARKER = "GR_OPENED_APP"

    private const val YOUTUBE_PACKAGES = "com.amazon.firetv.youtube com.google.android.youtube.tv com.google.android.youtube"
    private const val NETFLIX_PACKAGE = "com.netflix.ninja"
    private const val DISNEY_PACKAGE = "com.disney.disneyplus"

    const val GLASSDOCK_PACKAGE = "com.glassdock.launcher"
    private const val LINK_COMPONENT = "$GLASSDOCK_PACKAGE/.RemoteLinkActivity"

    /**
     * NEW_TASK | MULTIPLE_TASK. Without MULTIPLE_TASK, once a website viewer opened from the
     * phone is left in the background, Android just brings that old task forward and never
     * delivers the next link (or data request) to Glass Dock.
     */
    private const val FRESH_TASK_FLAGS = "0x18000000"

    /** Wraps [value] in single quotes for /system/bin/sh. */
    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * Argument for `input text`. Spaces become "%s" (the only escape `input text` understands);
     * characters it can't type (emoji, most accents) are dropped by [typeableText] first.
     */
    fun inputTextArg(text: String): String = shellQuote(text.replace(" ", "%s"))

    /** Keeps printable ASCII; `input text` can't type anything else on Fire OS. */
    fun typeableText(text: String): String = text.filter { it in ' '..'~' }

    /** Commands that type [text] into the focused field; newlines become Enter presses. */
    fun typeTextCommands(inputCmd: String, text: String): List<String> {
        val commands = mutableListOf<String>()
        text.split('\n').forEachIndexed { index, line ->
            if (index > 0) commands += "$inputCmd keyevent ${Keys.ENTER}"
            val typeable = typeableText(line)
            if (typeable.isNotEmpty()) commands += "$inputCmd text ${inputTextArg(typeable)}"
        }
        return commands
    }

    /** One command pressing Delete [count] times (`input keyevent` accepts several codes). */
    fun deleteCommand(inputCmd: String, count: Int): String? {
        if (count <= 0) return null
        return "$inputCmd keyevent " + List(count.coerceAtMost(200)) { Keys.DEL }.joinToString(" ")
    }

    fun keyCommand(inputCmd: String, keyCode: Int, longPress: Boolean = false): String =
        if (longPress) "$inputCmd keyevent --longpress $keyCode" else "$inputCmd keyevent $keyCode"

    /** Opens [url] on the TV in Glass Dock's website viewer, or pins it to Glass Dock's Home. */
    fun glassDockLinkCommand(url: String, pin: Boolean, title: String?): String {
        val sb = StringBuilder("am start -n $LINK_COMPONENT -f $FRESH_TASK_FLAGS --es url ${shellQuote(url)}")
        sb.append(" --es mode ").append(if (pin) "pin" else "open")
        if (!title.isNullOrBlank()) sb.append(" --es title ").append(shellQuote(title.trim()))
        return sb.toString()
    }

    /** Fallback when Glass Dock isn't installed: let the TV pick an app for the link. */
    fun genericOpenCommand(url: String): String =
        "am start -a android.intent.action.VIEW -d ${shellQuote(url)}"

    /**
     * YouTube, Netflix and Disney+ links open in the real app on the TV. Returns null for
     * anything else. The script tries each candidate app that's installed; it prints
     * [NO_APP_MARKER] when none is, or [OPENED_APP_MARKER] when the app rejected the link
     * and was opened at its own home screen instead.
     */
    fun smartLink(url: String): SmartLink? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val query = parseQuery(uri.rawQuery)

        when {
            host == "youtu.be" || host == "youtube.com" || host == "music.youtube.com" || host == "youtube-nocookie.com" -> {
                val id = when {
                    host == "youtu.be" -> segments.firstOrNull()
                    segments.firstOrNull() in setOf("shorts", "live", "embed", "v") -> segments.getOrNull(1)
                    else -> query["v"]
                }?.takeIf { YOUTUBE_ID.matches(it) }
                val target = if (id != null) {
                    val start = query["t"] ?: query["start"]
                    "https://www.youtube.com/watch?v=$id" +
                        (start?.filter { it.isLetterOrDigit() }?.takeIf { it.isNotEmpty() }?.let { "&t=$it" } ?: "")
                } else {
                    query["list"]?.takeIf { YOUTUBE_LIST.matches(it) }?.let { "https://www.youtube.com/playlist?list=$it" }
                        ?: return null
                }
                return SmartLink("YouTube", appScript(YOUTUBE_PACKAGES, "am start -a android.intent.action.VIEW -d ${shellQuote(target)} -p \$p"))
            }

            host == "netflix.com" -> {
                val index = segments.indexOfFirst { it == "title" || it == "watch" }
                val id = segments.getOrNull(index + 1)?.takeIf { index >= 0 && it.all(Char::isDigit) }
                val launch = if (id == null) {
                    launcherCommand()
                } else {
                    val data = if (segments[index] == "watch") "http://www.netflix.com/watch/$id" else "netflix://title/$id"
                    "am start -n \$p/.MainActivity -a android.intent.action.VIEW -d ${shellQuote(data)} -f 0x10808000 -e source 30"
                }
                return SmartLink("Netflix", appScript(NETFLIX_PACKAGE, launch))
            }

            host == "disneyplus.com" || host == "apps.disneyplus.com" -> {
                val launch = if (segments.isEmpty()) launcherCommand()
                else "am start -a android.intent.action.VIEW -d ${shellQuote(url)} -p \$p"
                return SmartLink("Disney+", appScript(DISNEY_PACKAGE, launch))
            }

            else -> return null
        }
    }

    private val YOUTUBE_ID = Regex("^[A-Za-z0-9_-]{6,20}$")
    private val YOUTUBE_LIST = Regex("^[A-Za-z0-9_-]{10,64}$")

    private fun launcherCommand() = "monkey -p \$p -c android.intent.category.LEANBACK_LAUNCHER 1"

    /**
     * Runs [launch] (which refers to the package as \$p) for the first of [packages] that's
     * installed. If the app refuses the link, opens the app itself.
     */
    private fun appScript(packages: String, launch: String): String =
        "for p in $packages; do if pm path \$p >/dev/null 2>&1; then " +
            "out=\$($launch 2>&1); echo \"\$out\"; " +
            "case \"\$out\" in *Error*|*Exception*|*\"No activities\"*) " +
            "${launcherCommand()} >/dev/null 2>&1; echo $OPENED_APP_MARKER;; esac; exit 0; fi; done; echo $NO_APP_MARKER"

    private fun parseQuery(raw: String?): Map<String, String> =
        raw.orEmpty().split('&').mapNotNull { part ->
            val key = part.substringBefore('=', "")
            if (key.isEmpty()) null else key to java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
        }.toMap()

    // ------------------------------------------------------------------ sleep timer

    private const val SLEEP_DIR = "/data/local/tmp"
    private const val SLEEP_PID = "$SLEEP_DIR/glassremote-sleep.pid"
    private const val SLEEP_END = "$SLEEP_DIR/glassremote-sleep.end"

    /**
     * Starts a timer on the TV itself (so the phone can be switched off or leave the house) that
     * puts the TV to sleep after [minutes]. Replaces any timer already running.
     */
    fun sleepTimerStartCommand(minutes: Int): String {
        val seconds = minutes.coerceIn(1, 24 * 60) * 60
        // The end time doubles as the timer's ID: when it fires, the timer only sleeps the TV if
        // it's still the current one (not cancelled or replaced in the meantime).
        return "${sleepTimerCancelCommand()}; " +
            "e=\$((\$(date +%s) + $seconds)); echo \$e > $SLEEP_END; " +
            "nohup sh -c 'sleep $seconds; if [ \"\$(cat $SLEEP_END 2>/dev/null)\" = \"'\$e'\" ]; then " +
            "input keyevent ${Keys.SLEEP}; rm -f $SLEEP_PID $SLEEP_END; fi' >/dev/null 2>&1 </dev/null & " +
            "echo \$! > $SLEEP_PID; echo ok"
    }

    /** The waiting shell defers signals until its `sleep` ends, so stop the `sleep` too. */
    fun sleepTimerCancelCommand(): String =
        "if [ -f $SLEEP_PID ]; then p=\$(cat $SLEEP_PID); pkill -P \$p 2>/dev/null; kill \$p 2>/dev/null; fi; " +
            "rm -f $SLEEP_PID $SLEEP_END"

    /** Prints the seconds left on the sleep timer, or "none". */
    fun sleepTimerStatusCommand(): String =
        "if [ -f $SLEEP_END ] && kill -0 \$(cat $SLEEP_PID 2>/dev/null) 2>/dev/null; " +
            "then echo \$((\$(cat $SLEEP_END) - \$(date +%s))); else echo none; fi"

    /** Parses [sleepTimerStatusCommand]'s output: seconds left, or null if no timer is running. */
    fun parseSleepTimerStatus(output: String): Int? =
        output.trim().lineSequence().lastOrNull()?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    // ------------------------------------------------------------------ Glass Dock data exchange

    /** Glass Dock's external files folder, which the ADB shell can read and write. */
    const val GLASSDOCK_EXCHANGE_DIR = "/sdcard/Android/data/$GLASSDOCK_PACKAGE/files"
    const val GLASSDOCK_APPS_FILE = "$GLASSDOCK_EXCHANGE_DIR/phone-apps.json"
    const val GLASSDOCK_BACKUP_FILE = "$GLASSDOCK_EXCHANGE_DIR/phone-backup.json"
    const val GLASSDOCK_RESTORE_FILE = "$GLASSDOCK_EXCHANGE_DIR/phone-restore.json"

    const val MODE_APPS = "apps"
    const val MODE_BACKUP = "backup"
    const val MODE_PREPARE = "prepare"
    const val MODE_RESTORE = "restore"

    fun glassDockModeCommand(mode: String): String = "am start -W -n $LINK_COMPONENT -f $FRESH_TASK_FLAGS --es mode $mode"

    /**
     * Asks Glass Dock to write [file] (mode "apps" or "backup"), waits up to ~10 s for it,
     * prints it and deletes it so nothing private is left in shared storage.
     */
    fun glassDockExportCommand(mode: String, file: String): String =
        "rm -f $file; ${glassDockModeCommand(mode)} >/dev/null 2>&1; i=0; " +
            "while [ ! -f $file ] && [ \$i -lt 40 ]; do sleep 0.25; i=\$((i+1)); done; " +
            "cat $file 2>/dev/null; rm -f $file"

    /** Opens a TV app by its launcher activity ("package/activity"), like a launcher would. */
    fun launchAppCommand(component: String): String =
        "am start -n ${shellQuote(component)} -a android.intent.action.MAIN -f 0x10200000"

    /**
     * Finds the link in shared text such as "Great article https://x.y/z via App".
     * Falls back to a bare domain ("example.com/page"). Returns null if there's no link.
     */
    fun extractUrl(shared: String?): String? {
        if (shared.isNullOrBlank()) return null
        val match = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE).find(shared)
        val candidate = match?.value?.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '\'', '"')
            ?: shared.trim().takeIf { !it.contains(' ') && it.contains('.') }?.let { "https://$it" }
            ?: return null
        return normalizeUrl(candidate)
    }

    /** Same rules as Glass Dock: http/https with a host; "example.com" gets https://. */
    fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(trimmed)
        val candidate = if (hasScheme) trimmed else "https://$trimmed"
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return candidate
    }

    /** "192.168.1.50", "192.168.1.50:5555" or "firetv.lan" → host and port (default 5555). */
    fun parseHost(raw: String): Pair<String, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val host = trimmed.substringBefore(':')
        val port = if (trimmed.contains(':')) trimmed.substringAfter(':').toIntOrNull() else 5555
        if (host.isEmpty() || port == null || port !in 1..65535) return null
        return host to port
    }
}
