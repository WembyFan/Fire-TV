package com.glassdock.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Data exchange with the Glass Remote phone app. The phone talks to the TV over ADB, so it
 * can't read Glass Dock's private settings directly: Glass Dock writes what the phone asks for
 * into its own external files folder (readable by the ADB shell), and the phone deletes the file
 * straight after reading it. Restores work the other way round.
 */
object PhoneBridge {

    const val APPS_FILE = "phone-apps.json"
    const val BACKUP_FILE = "phone-backup.json"
    const val RESTORE_FILE = "phone-restore.json"

    /** Settings files included in a backup. The updater's own state is left out on purpose. */
    val BACKUP_PREFS = listOf(
        "glassdock_prefs",
        "glassdock_screensaver",
        "glassdock_weather",
        "glassdock_webhooks"
    )

    private const val ICON_PX = 96

    fun exchangeDir(context: Context): File? = context.getExternalFilesDir(null)?.apply { mkdirs() }

    /** Writes the TV's launchable apps (and pinned websites) with small icons for the phone. */
    fun exportApps(context: Context): Boolean {
        val dir = exchangeDir(context) ?: return false
        val pm = context.packageManager
        val seen = mutableSetOf<String>()
        val apps = JSONArray()
        val queries = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        )
        val found = queries.flatMap { pm.queryIntentActivities(it, 0) }
            .filter { it.activityInfo.packageName != context.packageName && seen.add(it.activityInfo.packageName) }
            .map { it to it.loadLabel(pm).toString() }
            .sortedBy { it.second.lowercase() }
        for ((info, label) in found) {
            val activity = info.activityInfo
            apps.put(JSONObject().apply {
                put("label", label)
                put("package", activity.packageName)
                put("component", "${activity.packageName}/${activity.name}")
                runCatching { iconBase64(info.loadIcon(pm)) }.getOrNull()?.let { put("icon", it) }
            })
        }
        val websites = JSONArray()
        WebShortcutStore.load(context).forEach { shortcut ->
            websites.put(JSONObject().put("label", shortcut.title).put("url", shortcut.url))
        }
        val json = JSONObject().put("version", 1).put("apps", apps).put("websites", websites)
        return writeAtomically(File(dir, APPS_FILE), json.toString())
    }

    /** Writes Glass Dock's settings (Home layout, pinned websites, screensaver, weather, buttons). */
    fun exportBackup(context: Context): Boolean {
        val dir = exchangeDir(context) ?: return false
        val prefs = JSONObject()
        for (name in BACKUP_PREFS) {
            val entries = JSONObject()
            context.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                encode(value)?.let { entries.put(key, it) }
            }
            prefs.put(name, entries)
        }
        val json = JSONObject()
            .put("format", "glassdock-backup")
            .put("version", 1)
            .put("createdAt", System.currentTimeMillis())
            .put("glassDockVersion", runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: "")
            .put("prefs", prefs)
        return writeAtomically(File(dir, BACKUP_FILE), json.toString())
    }

    /**
     * Applies a backup the phone pushed to [RESTORE_FILE], replacing the current settings, then
     * deletes it. Returns a short message for the TV's toast.
     */
    fun importBackup(context: Context): Result<Int> = runCatching {
        val dir = exchangeDir(context) ?: error("storage unavailable")
        val file = File(dir, RESTORE_FILE)
        if (!file.exists()) error("no backup received")
        val text = file.readText()
        file.delete()
        val json = JSONObject(text)
        if (json.optString("format") != "glassdock-backup") error("that file isn't a Glass Dock backup")
        val prefs = json.getJSONObject("prefs")
        var restored = 0
        for (name in BACKUP_PREFS) {
            val entries = prefs.optJSONObject(name) ?: continue
            val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            entries.keys().forEach { key -> if (decodeInto(editor, key, entries.getJSONObject(key))) restored++ }
            editor.commit()
        }
        restored
    }

    private fun encode(value: Any?): JSONObject? = when (value) {
        is String -> JSONObject().put("t", "s").put("v", value)
        is Boolean -> JSONObject().put("t", "b").put("v", value)
        is Int -> JSONObject().put("t", "i").put("v", value)
        is Long -> JSONObject().put("t", "l").put("v", value)
        is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
        is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.filterIsInstance<String>()))
        else -> null
    }

    private fun decodeInto(editor: android.content.SharedPreferences.Editor, key: String, entry: JSONObject): Boolean {
        when (entry.optString("t")) {
            "s" -> editor.putString(key, entry.getString("v"))
            "b" -> editor.putBoolean(key, entry.getBoolean("v"))
            "i" -> editor.putInt(key, entry.getInt("v"))
            "l" -> editor.putLong(key, entry.getLong("v"))
            "f" -> editor.putFloat(key, entry.getDouble("v").toFloat())
            "ss" -> {
                val array = entry.getJSONArray("v")
                editor.putStringSet(key, (0 until array.length()).map { array.getString(it) }.toSet())
            }
            else -> return false
        }
        return true
    }

    private fun iconBase64(drawable: Drawable): String {
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, ICON_PX, ICON_PX)
        drawable.draw(canvas)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Write then rename, so the phone never reads a half-written file. */
    private fun writeAtomically(target: File, text: String): Boolean = runCatching {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeText(text)
        target.delete()
        temp.renameTo(target) || error("rename failed")
    }.isSuccess
}
