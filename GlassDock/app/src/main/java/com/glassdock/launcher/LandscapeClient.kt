package com.glassdock.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

data class LandscapePhoto(
    val url: String,
    val title: String
)

/**
 * Fetches Bing daily 1080p landscape photos with a bounded on-disk cache and shared
 * background executor so screensaver transitions stay fast and network-light.
 */
object LandscapeClient {

    private const val FEED_URL =
        "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=en-US"
    private const val MAX_CACHED_FILES = 12

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "glassdock-landscapes").apply { isDaemon = true }
    }

    @Volatile
    private var cachedPlaylist: List<LandscapePhoto> = emptyList()

    fun fetchPlaylistAsync(context: Context, onResult: (List<LandscapePhoto>) -> Unit) {
        val appContext = context.applicationContext
        val existing = cachedPlaylist
        if (existing.isNotEmpty()) {
            mainHandler.post { onResult(existing) }
            return
        }

        executor.execute {
            val photos = runCatching { queryFeed() }.getOrDefault(emptyList())
            if (photos.isNotEmpty()) {
                cachedPlaylist = photos
                pruneDiskCache(appContext, photos)
            }
            mainHandler.post { onResult(photos) }
        }
    }

    fun loadBitmapAsync(
        context: Context,
        photo: LandscapePhoto,
        onResult: (Bitmap?) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val bitmap = runCatching { loadOrDownloadBitmap(appContext, photo.url) }.getOrNull()
            mainHandler.post { onResult(bitmap) }
        }
    }

    private fun queryFeed(): List<LandscapePhoto> {
        val conn = (URL(FEED_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
        }
        return try {
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val images = JSONObject(body).getJSONArray("images")
            List(images.length()) { i ->
                val item = images.getJSONObject(i)
                val urlBase = item.getString("urlbase")
                val rawCopyright = item.optString("copyright", "")
                val cleanTitle = rawCopyright.substringBefore(" (").trim()
                    .ifEmpty { item.optString("title", "") }
                LandscapePhoto("https://www.bing.com${urlBase}_1920x1080.jpg", cleanTitle)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun loadOrDownloadBitmap(context: Context, urlString: String): Bitmap? {
        val cacheFile = cacheFileFor(context, urlString)
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            decodeFile(cacheFile)?.let { return it }
            cacheFile.delete()
        }

        val dir = cacheFile.parentFile
        if (dir != null && !dir.exists()) dir.mkdirs()

        val tempFile = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 7000
        }
        return try {
            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            }
            if (cacheFile.exists()) cacheFile.delete()
            tempFile.renameTo(cacheFile)
            decodeFile(cacheFile)
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeFile(file: File): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun pruneDiskCache(context: Context, activePhotos: List<LandscapePhoto>) {
        val dir = File(context.cacheDir, "landscapes")
        if (!dir.exists()) return
        val keepNames = activePhotos.map { hashKey(it.url) + ".jpg" }.toSet()
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        files.forEachIndexed { idx, file ->
            if (file.name.endsWith(".tmp") || (file.name !in keepNames && idx >= MAX_CACHED_FILES)) {
                file.delete()
            }
        }
    }

    private fun cacheFileFor(context: Context, url: String): File {
        val dir = File(context.cacheDir, "landscapes")
        return File(dir, "${hashKey(url)}.jpg")
    }

    private fun hashKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
