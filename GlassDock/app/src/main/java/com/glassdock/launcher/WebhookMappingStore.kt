package com.glassdock.launcher

import android.content.Context
import android.view.KeyEvent
import java.net.URL

enum class TriggerMode(val storageValue: String, val label: String) {
    SINGLE_PRESS("SINGLE_PRESS", "Single Press"),
    LONG_PRESS("LONG_PRESS", "Long Press");

    companion object {
        fun fromStorage(raw: String?): TriggerMode {
            return entries.firstOrNull { it.storageValue.equals(raw, ignoreCase = true) }
                ?: SINGLE_PRESS
        }
    }
}

enum class WebhookSlot(
    val id: String,
    val title: String,
    val accentHex: String,
    val urlHint: String
) {
    VOLUME_UP(
        id = "vol_up",
        title = "Volume Up",
        accentHex = "#38BDF8",
        urlHint = "http://YOUR_HOMEASSISTANT_IP/api/webhook/firetv_vol_up"
    ),
    VOLUME_DOWN(
        id = "vol_down",
        title = "Volume Down",
        accentHex = "#A78BFA",
        urlHint = "http://YOUR_HOMEASSISTANT_IP/api/webhook/firetv_vol_down"
    ),
    MUTE(
        id = "mute",
        title = "Mute",
        accentHex = "#F472B6",
        urlHint = "http://YOUR_HOMEASSISTANT_IP/api/webhook/firetv_mute"
    )
}

data class KeyWebhookMapping(
    val slot: WebhookSlot,
    val enabled: Boolean,
    val keyCode: Int,
    val triggerMode: TriggerMode,
    val webhookUrl: String
) {
    val isActive: Boolean
        get() = enabled &&
            keyCode != KeyEvent.KEYCODE_UNKNOWN &&
            WebhookMappingStore.isValidWebhookUrl(webhookUrl)
}

/**
 * Persists user-configured remote button -> Home Assistant webhook mappings in SharedPreferences
 * and maintains an in-memory snapshot for zero-I/O lookup inside AccessibilityService.onKeyEvent.
 */
object WebhookMappingStore {

    private const val PREFS_NAME = "glassdock_webhooks"

    @Volatile
    private var cachedMappings: List<KeyWebhookMapping>? = null

    fun loadAll(context: Context): List<KeyWebhookMapping> {
        cachedMappings?.let { return it }
        return reload(context)
    }

    @Synchronized
    fun reload(context: Context): List<KeyWebhookMapping> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loaded = WebhookSlot.entries.map { slot ->
            KeyWebhookMapping(
                slot = slot,
                enabled = prefs.getBoolean(enabledKey(slot), true),
                keyCode = prefs.getInt(keyCodeKey(slot), KeyEvent.KEYCODE_UNKNOWN),
                triggerMode = TriggerMode.fromStorage(
                    prefs.getString(triggerKey(slot), TriggerMode.SINGLE_PRESS.storageValue)
                ),
                webhookUrl = prefs.getString(urlKey(slot), "").orEmpty().trim()
            )
        }
        cachedMappings = loaded
        return loaded
    }

    fun loadSlot(context: Context, slot: WebhookSlot): KeyWebhookMapping {
        return loadAll(context).first { it.slot == slot }
    }

    @Synchronized
    fun saveMapping(context: Context, mapping: KeyWebhookMapping) {
        val cleanedUrl = mapping.webhookUrl.trim()
        val normalized = mapping.copy(webhookUrl = cleanedUrl)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(enabledKey(normalized.slot), normalized.enabled)
            .putInt(keyCodeKey(normalized.slot), normalized.keyCode)
            .putString(triggerKey(normalized.slot), normalized.triggerMode.storageValue)
            .putString(urlKey(normalized.slot), normalized.webhookUrl)
            .apply()

        val current = (cachedMappings ?: reload(context)).toMutableList()
        val index = current.indexOfFirst { it.slot == normalized.slot }
        if (index >= 0) {
            current[index] = normalized
        } else {
            current.add(normalized)
        }
        cachedMappings = current.toList()
    }

    fun activeMappingsForKey(context: Context, keyCode: Int): List<KeyWebhookMapping> {
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return emptyList()
        return loadAll(context).filter { it.isActive && it.keyCode == keyCode }
    }

    fun activeCount(context: Context): Int {
        return loadAll(context).count { it.isActive }
    }

    fun formatKeyName(keyCode: Int): String {
        return if (keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            "Not bound"
        } else {
            KeyEvent.keyCodeToString(keyCode)
        }
    }

    fun isValidWebhookUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val parsed = URL(trimmed)
            val schemeValid = parsed.protocol.equals("http", ignoreCase = true) ||
                parsed.protocol.equals("https", ignoreCase = true)
            schemeValid && !parsed.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    private fun enabledKey(slot: WebhookSlot) = "${slot.id}_enabled"
    private fun keyCodeKey(slot: WebhookSlot) = "${slot.id}_keycode"
    private fun triggerKey(slot: WebhookSlot) = "${slot.id}_trigger"
    private fun urlKey(slot: WebhookSlot) = "${slot.id}_url"
}
