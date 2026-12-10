package com.glassdock.launcher

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class WebhookResult(
    val success: Boolean,
    val statusCode: Int,
    val message: String
)

/**
 * Lightweight, non-blocking HTTP POST dispatcher for local Home Assistant webhooks.
 * Uses java.net.HttpURLConnection on a small daemon thread pool with short timeouts so
 * key interception never blocks the main thread or adds APK bloat.
 */
object WebhookDispatcher {

    private const val TAG = "GlassDockWebhook"
    private const val CONNECT_TIMEOUT_MS = 1_500
    private const val READ_TIMEOUT_MS = 1_500

    private val threadCounter = AtomicInteger(1)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val executor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "glassdock-webhook-${threadCounter.getAndIncrement()}").apply {
            isDaemon = true
        }
    }

    fun dispatchAsync(rawUrl: String, onResult: ((WebhookResult) -> Unit)? = null) {
        val trimmed = rawUrl.trim()
        if (!WebhookMappingStore.isValidWebhookUrl(trimmed)) {
            if (onResult != null) {
                mainHandler.post {
                    onResult(WebhookResult(false, -1, "Enter a valid http:// or https:// URL"))
                }
            }
            return
        }

        executor.execute {
            val result = executePost(trimmed)
            if (!result.success) {
                Log.w(TAG, "Webhook POST failed for $trimmed: ${result.message}")
            }
            if (onResult != null) {
                mainHandler.post { onResult(result) }
            }
        }
    }

    internal fun executePost(urlString: String): WebhookResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                doOutput = true
                setFixedLengthStreamingMode(0)
                setRequestProperty("User-Agent", "GlassDock/${BuildConfig.VERSION_NAME}")
            }
            conn.outputStream.use { /* Empty POST body for Home Assistant webhook */ }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            runCatching { stream?.use { it.readBytes() } }

            if (code in 200..299) {
                WebhookResult(true, code, "Webhook sent (HTTP $code)")
            } else {
                WebhookResult(false, code, "Webhook failed (HTTP $code)")
            }
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            WebhookResult(false, -1, "Webhook error: $detail")
        } finally {
            conn?.disconnect()
        }
    }
}
