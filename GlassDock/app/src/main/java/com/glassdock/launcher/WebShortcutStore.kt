package com.glassdock.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/**
 * A user-defined website shortcut that opens in Glass Dock's built-in [WebViewActivity].
 */
data class WebShortcut(
    val id: String,
    val title: String,
    val url: String
)

/**
 * Persists website shortcuts and exposes them as [AppSpec] entries so they can be pinned to the
 * Home shelf / Glass Dock and listed in All Apps exactly like installed apps.
 */
object WebShortcutStore {

    private const val PREFS_NAME = "glassdock_prefs"
    private const val KEY_SHORTCUTS = "web_shortcuts_json"
    const val ID_PREFIX = "web:"
    const val MAX_SHORTCUTS = 16

    private val palettes = listOf(
        Triple("#38BDF8", "#1E3A5F", "#0F2038"),
        Triple("#A78BFA", "#3B2667", "#1F143A"),
        Triple("#34D399", "#134E4A", "#0A2C2A"),
        Triple("#FB923C", "#6B2F12", "#3A1909"),
        Triple("#F472B6", "#641E44", "#360F24"),
        Triple("#60A5FA", "#1D3557", "#0E1B2E")
    )

    fun load(context: Context): List<WebShortcut> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SHORTCUTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { idx ->
                val obj = array.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id")
                val url = obj.optString("url")
                if (id.isBlank() || url.isBlank()) return@mapNotNull null
                WebShortcut(id, obj.optString("title").ifBlank { defaultTitleFor(url) }, url)
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Adds a shortcut after normalising [rawUrl].
     *
     * @return the stored shortcut, or null when the URL is invalid or the list is full.
     */
    fun add(context: Context, rawTitle: String, rawUrl: String): WebShortcut? {
        val url = normalizeUrl(rawUrl) ?: return null
        val current = load(context)
        if (current.size >= MAX_SHORTCUTS) return null
        val title = rawTitle.trim().ifEmpty { defaultTitleFor(url) }
        val shortcut = WebShortcut(ID_PREFIX + UUID.randomUUID().toString().take(8), title, url)
        save(context, current + shortcut)
        return shortcut
    }

    fun remove(context: Context, id: String) {
        save(context, load(context).filterNot { it.id == id })
    }

    fun find(context: Context, id: String): WebShortcut? = load(context).firstOrNull { it.id == id }

    fun asAppSpecs(context: Context): List<AppSpec> = load(context).map(::toAppSpec)

    fun toAppSpec(shortcut: WebShortcut): AppSpec {
        val palette = palettes[(shortcut.url.hashCode() and 0x7fffffff) % palettes.size]
        return AppSpec(
            id = shortcut.id,
            label = shortcut.title,
            category = "Website",
            tagline = hostOf(shortcut.url) ?: shortcut.url,
            accentHex = palette.first,
            tileTopHex = palette.second,
            tileBottomHex = palette.third,
            packages = emptyList(),
            webUrl = shortcut.url
        )
    }

    private fun save(context: Context, shortcuts: List<WebShortcut>) {
        val array = JSONArray()
        shortcuts.forEach { s ->
            array.put(JSONObject().put("id", s.id).put("title", s.title).put("url", s.url))
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SHORTCUTS, array.toString())
            .apply()
    }

    /**
     * Turns user input such as "example.com/page" into "https://example.com/page".
     * Only http and https URLs with a host are accepted.
     */
    fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(trimmed)
        val candidate = if (hasScheme) trimmed else "https://$trimmed"
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host ?: return null
        if (host.isBlank()) return null
        return candidate
    }

    fun hostOf(url: String): String? =
        runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }

    /** "https://www.bbc.co.uk/news" → "BBC"; IP addresses and "localhost" are kept as-is. */
    fun defaultTitleFor(url: String): String {
        val host = hostOf(url) ?: return "Website"
        if (host.first().isDigit() || host.startsWith("[") || !host.contains('.')) return host
        // Use the site's own label, not a subdomain or the domain suffix:
        // en.wikipedia.org -> Wikipedia, www.bbc.co.uk -> BBC, m.youtube.com -> Youtube.
        val labels = host.split('.').filter { it.isNotEmpty() }
        val secondLevel = labels.getOrNull(labels.size - 2)
        val suffixLength = if (labels.size >= 3 && labels.last().length == 2 &&
            secondLevel in SECOND_LEVEL_SUFFIXES
        ) 2 else 1
        val name = labels.getOrNull(labels.size - suffixLength - 1) ?: labels.first()
        return if (name.length <= 3) name.uppercase() else name.replaceFirstChar { it.uppercase() }
    }

    private val SECOND_LEVEL_SUFFIXES = setOf("co", "com", "org", "net", "gov", "ac", "edu", "ltd", "plc")
}
