package com.glassdock.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

/** An app on the TV, or a website pinned in Glass Dock. */
data class TvApp(val label: String, val component: String?, val url: String?, val iconBase64: String?) {
    fun icon(): Bitmap? = iconBase64?.let {
        runCatching { Base64.decode(it, Base64.DEFAULT).let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } }.getOrNull()
    }
}

/** The TV's app list, read from Glass Dock and cached on the phone so the Apps tab opens instantly. */
object TvApps {

    private const val CACHE_FILE = "tv-apps.json"

    fun cached(context: Context): List<TvApp> =
        runCatching { parse(File(context.filesDir, CACHE_FILE).readText()) }.getOrDefault(emptyList())

    /** Asks Glass Dock on the TV for its app list. Background thread only. */
    fun refreshBlocking(context: Context): Result<List<TvApp>> = runCatching {
        val output = TvConnection.runBlocking(
            Commands.glassDockExportCommand(Commands.MODE_APPS, Commands.GLASSDOCK_APPS_FILE)
        ).getOrThrow().output.trim()
        if (!output.startsWith("{")) error("Glass Dock didn't answer. Update it from the Setup tab.")
        val apps = parse(output)
        File(context.filesDir, CACHE_FILE).writeText(output)
        apps
    }

    private fun parse(text: String): List<TvApp> {
        val json = JSONObject(text)
        val result = mutableListOf<TvApp>()
        json.optJSONArray("apps")?.let { array ->
            for (i in 0 until array.length()) {
                val app = array.getJSONObject(i)
                result += TvApp(app.getString("label"), app.getString("component"), null, app.optString("icon").ifEmpty { null })
            }
        }
        json.optJSONArray("websites")?.let { array ->
            for (i in 0 until array.length()) {
                val site = array.getJSONObject(i)
                result += TvApp(site.getString("label"), null, site.getString("url"), null)
            }
        }
        return result
    }
}

/** Backs up and restores Glass Dock's settings (Home layout, pinned websites, screensaver…). */
object GlassDockBackup {

    private const val FORMAT = "glassdock-backup"

    /** Reads the settings from Glass Dock on the TV as JSON. Background thread only. */
    fun fetchBlocking(): Result<String> = runCatching {
        val output = TvConnection.runBlocking(
            Commands.glassDockExportCommand(Commands.MODE_BACKUP, Commands.GLASSDOCK_BACKUP_FILE)
        ).getOrThrow().output.trim()
        if (!isBackup(output)) error("Glass Dock didn't answer. Update it from the Setup tab, then try again.")
        output
    }

    /** Sends [json] to the TV and has Glass Dock apply it. Background thread only. */
    fun restoreBlocking(context: Context, json: String): Result<Unit> = runCatching {
        if (!isBackup(json)) error("That file isn't a Glass Dock backup")
        // Make sure Glass Dock's folder exists (and belongs to it) before copying into it.
        TvConnection.runBlocking(Commands.glassDockModeCommand(Commands.MODE_PREPARE)).getOrThrow()
        val temp = File(context.cacheDir, "restore.json").apply { writeText(json) }
        try {
            TvConnection.pushBlocking(temp, Commands.GLASSDOCK_RESTORE_FILE).getOrThrow()
        } finally {
            temp.delete()
        }
        TvConnection.runBlocking(Commands.glassDockModeCommand(Commands.MODE_RESTORE)).getOrThrow()
    }

    fun isBackup(text: String): Boolean =
        runCatching { JSONObject(text).optString("format") == FORMAT }.getOrDefault(false)

    /** "Saved 10 Dec 2026, 09:30 · 42 settings" for the restore confirmation. */
    fun describe(text: String): String = runCatching {
        val json = JSONObject(text)
        val prefs = json.getJSONObject("prefs")
        var count = 0
        prefs.keys().forEach { count += prefs.getJSONObject(it).length() }
        val created = json.optLong("createdAt").takeIf { it > 0 }
            ?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
        listOfNotNull(created?.let { "Saved $it" }, "$count settings").joinToString(" · ")
    }.getOrDefault("Glass Dock backup")
}
