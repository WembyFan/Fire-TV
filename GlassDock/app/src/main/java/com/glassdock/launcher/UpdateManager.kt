package com.glassdock.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256Url: String?,
    val sha256Digest: String?
)

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data class UpToDate(val currentVersion: String) : UpdateState()
    data class Available(val release: ReleaseInfo) : UpdateState()
    data class Downloading(
        val release: ReleaseInfo,
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState()

    data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UpdateState()
    data class Error(val message: String, val release: ReleaseInfo? = null) : UpdateState()
}

/**
 * Checks GitHub Releases for newer Glass Dock APKs, downloads & verifies them (SHA-256 +
 * package/signature compatibility), and launches the system package installer safely on
 * Fire TV and Android TV.
 */
object UpdateManager {

    private const val PREFS_NAME = "glassdock_updater"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_ETAG = "latest_release_etag"
    private const val KEY_CACHED_JSON = "latest_release_json"
    private const val KEY_AUTO_DOWNLOAD = "auto_download_enabled"

    private const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val DOWNLOAD_TIMEOUT_MS = 30_000
    private const val INSTALL_REDIRECT_PAUSE_MS = 90_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "glassdock-updater").apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArraySet<(UpdateState) -> Unit>()
    private val busy = AtomicBoolean(false)

    @Volatile
    var currentState: UpdateState = UpdateState.Idle
        private set

    fun currentVersionName(context: Context): String {
        val pkgVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        return pkgVersion?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
    }

    @Suppress("DEPRECATION")
    fun currentVersionCode(context: Context): Long {
        val info = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull() ?: return BuildConfig.VERSION_CODE.toLong()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    fun isAutoDownloadEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_DOWNLOAD, true)
    }

    fun setAutoDownloadEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_DOWNLOAD, enabled).apply()
    }

    fun addListener(listener: (UpdateState) -> Unit) {
        listeners.add(listener)
        mainHandler.post { listener(currentState) }
    }

    fun removeListener(listener: (UpdateState) -> Unit) {
        listeners.remove(listener)
    }

    fun cleanupObsoleteApks(context: Context) {
        val appContext = context.applicationContext
        executor.execute {
            val dir = updatesDir(appContext)
            if (!dir.exists()) return@execute
            val installedVersion = currentVersionName(appContext)
            dir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part")) {
                    file.delete()
                } else if (file.name.startsWith("glassdock-") && file.name.endsWith(".apk")) {
                    val fileVersion = file.name.removePrefix("glassdock-").removeSuffix(".apk")
                    if (!UpdateVersion.isNewer(fileVersion, installedVersion)) {
                        file.delete()
                    }
                }
            }
        }
    }

    /** False when this build was compiled without an update repository (see app/build.gradle.kts). */
    val isUpdaterEnabled: Boolean
        get() = BuildConfig.GITHUB_REPO.isNotBlank()

    fun checkForUpdates(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        if (!isUpdaterEnabled) {
            updateState(UpdateState.Error("Auto-updates are off in this custom build"))
            return
        }
        if (!force && !shouldAutoCheck(appContext)) {
            restoreCachedReadyStateIfAny(appContext)
            return
        }
        if (!busy.compareAndSet(false, true)) return

        updateState(UpdateState.Checking)
        executor.execute {
            try {
                val release = fetchLatestRelease(appContext)
                prefs(appContext).edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

                val installed = currentVersionName(appContext)
                if (release == null) {
                    updateState(UpdateState.UpToDate(installed))
                    return@execute
                }

                if (!UpdateVersion.isNewer(release.versionName, installed)) {
                    updateState(UpdateState.UpToDate(installed))
                    return@execute
                }

                val existingApk = apkFileFor(appContext, release.versionName)
                if (existingApk.exists() && validateDownloadedApk(appContext, existingApk, release) == null) {
                    updateState(UpdateState.ReadyToInstall(release, existingApk))
                    return@execute
                }

                updateState(UpdateState.Available(release))

                if (isAutoDownloadEnabled(appContext)) {
                    downloadAndVerifyInternal(appContext, release)
                }
            } catch (e: Exception) {
                if (force) {
                    updateState(UpdateState.Error(e.message ?: "Update check failed"))
                } else {
                    updateState(UpdateState.Idle)
                }
            } finally {
                busy.set(false)
            }
        }
    }

    fun downloadUpdate(context: Context, release: ReleaseInfo) {
        val appContext = context.applicationContext
        if (!busy.compareAndSet(false, true)) return

        executor.execute {
            try {
                downloadAndVerifyInternal(appContext, release)
            } catch (e: Exception) {
                updateState(UpdateState.Error(e.message ?: "Download failed", release))
            } finally {
                busy.set(false)
            }
        }
    }

    fun installUpdate(activity: Activity, apkFile: File): Boolean {
        if (!apkFile.exists()) {
            Toast.makeText(activity, "Update APK not found — please download again", Toast.LENGTH_SHORT).show()
            updateState(UpdateState.Idle)
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            HomeRedirectService.pauseRedirectTemporarily(INSTALL_REDIRECT_PAUSE_MS)
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            val opened = runCatching { activity.startActivity(settingsIntent) }.isSuccess
            val msg = if (opened) {
                "Enable 'Install unknown apps' for Glass Dock, then press Back to install"
            } else {
                "Enable 'Install unknown apps' for Glass Dock in Developer Options"
            }
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            return false
        }

        val apkUri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        HomeRedirectService.pauseRedirectTemporarily(INSTALL_REDIRECT_PAUSE_MS)
        val launched = runCatching { activity.startActivity(installIntent) }.isSuccess
        if (!launched) {
            Toast.makeText(activity, "Could not launch system installer", Toast.LENGTH_LONG).show()
        }
        return launched
    }

    private fun restoreCachedReadyStateIfAny(context: Context) {
        if (currentState !is UpdateState.Idle) return
        val cachedJson = prefs(context).getString(KEY_CACHED_JSON, null) ?: return
        val release = runCatching { parseReleaseJson(JSONObject(cachedJson)) }.getOrNull() ?: return
        val installed = currentVersionName(context)
        if (!UpdateVersion.isNewer(release.versionName, installed)) return

        val apk = apkFileFor(context, release.versionName)
        if (apk.exists()) {
            updateState(UpdateState.ReadyToInstall(release, apk))
        } else {
            updateState(UpdateState.Available(release))
        }
    }

    private fun shouldAutoCheck(context: Context): Boolean {
        val lastCheck = prefs(context).getLong(KEY_LAST_CHECK_MS, 0L)
        return System.currentTimeMillis() - lastCheck >= CHECK_INTERVAL_MS
    }

    private fun fetchLatestRelease(context: Context): ReleaseInfo? {
        val url = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
        val savedEtag = prefs(context).getString(KEY_ETAG, null)
        val savedJson = prefs(context).getString(KEY_CACHED_JSON, null)

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "GlassDock/${currentVersionName(context)}")
            if (!savedEtag.isNullOrBlank() && !savedJson.isNullOrBlank()) {
                setRequestProperty("If-None-Match", savedEtag)
            }
        }

        return try {
            when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    savedJson?.let { parseReleaseJson(JSONObject(it)) }
                }

                HttpURLConnection.HTTP_OK -> {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val etag = conn.getHeaderField("ETag")
                    prefs(context).edit()
                        .putString(KEY_CACHED_JSON, body)
                        .apply { if (!etag.isNullOrBlank()) putString(KEY_ETAG, etag) }
                        .apply()
                    parseReleaseJson(JSONObject(body))
                }

                HttpURLConnection.HTTP_NOT_FOUND -> null
                403 -> throw IllegalStateException("GitHub API rate limit reached — try again later")
                else -> throw IllegalStateException("GitHub returned HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseReleaseJson(json: JSONObject): ReleaseInfo? {
        if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
            return null
        }

        val tagName = json.optString("tag_name", "").trim()
        val versionName = UpdateVersion.normalizeTag(tagName)
        if (versionName.isEmpty()) return null

        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        var apkSize = 0L
        var apkDigest: String? = null
        var sha256Url: String? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val downloadUrl = asset.optString("browser_download_url", "")
            if (downloadUrl.isBlank()) continue

            if (name.endsWith(".apk", ignoreCase = true) && apkUrl == null) {
                apkUrl = downloadUrl
                apkSize = asset.optLong("size", 0L)
                apkDigest = UpdateVersion.parseSha256(asset.optString("digest", ""))
            } else if (name.endsWith(".sha256", ignoreCase = true) ||
                name.equals("SHA256SUMS.txt", ignoreCase = true)
            ) {
                sha256Url = downloadUrl
            }
        }

        val resolvedApkUrl = apkUrl ?: return null
        val notes = json.optString("body", "").trim()
        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = notes,
            apkUrl = resolvedApkUrl,
            apkSizeBytes = apkSize,
            sha256Url = sha256Url,
            sha256Digest = apkDigest
        )
    }

    private fun downloadAndVerifyInternal(context: Context, release: ReleaseInfo) {
        val dir = updatesDir(context).apply { mkdirs() }
        val targetApk = apkFileFor(context, release.versionName)
        val partFile = File(dir, "${targetApk.name}.part")

        updateState(UpdateState.Downloading(release, 0, 0L, release.apkSizeBytes))

        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = DOWNLOAD_TIMEOUT_MS
            setRequestProperty("User-Agent", "GlassDock/${currentVersionName(context)}")
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("APK download failed (HTTP $code)")
            }

            val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            var lastReportedPct = -1

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val pct = if (totalBytes > 0L) {
                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        if (pct != lastReportedPct && (pct == 100 || pct - lastReportedPct >= 3)) {
                            lastReportedPct = pct
                            updateState(UpdateState.Downloading(release, pct, downloaded, totalBytes))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            partFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }

        val expectedSha256 = resolveExpectedSha256(context, release)
        if (expectedSha256 != null) {
            val actualSha256 = computeSha256(partFile)
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                partFile.delete()
                throw IllegalStateException("APK integrity check failed (SHA-256 mismatch)")
            }
        }

        val validationError = validateDownloadedApk(context, partFile, release)
        if (validationError != null) {
            partFile.delete()
            throw IllegalStateException(validationError)
        }

        if (targetApk.exists()) targetApk.delete()
        if (!partFile.renameTo(targetApk)) {
            partFile.delete()
            throw IllegalStateException("Failed to save downloaded APK")
        }

        updateState(UpdateState.ReadyToInstall(release, targetApk))
    }

    private fun resolveExpectedSha256(context: Context, release: ReleaseInfo): String? {
        if (!release.sha256Digest.isNullOrBlank()) return release.sha256Digest
        val url = release.sha256Url ?: return null

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", "GlassDock/${currentVersionName(context)}")
        }
        return try {
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                UpdateVersion.parseSha256(body)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun validateDownloadedApk(
        context: Context,
        apkFile: File,
        release: ReleaseInfo
    ): String? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return "Downloaded file is not a valid Android APK"

        if (archiveInfo.packageName != context.packageName) {
            return "APK package mismatch (${archiveInfo.packageName})"
        }

        val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            archiveInfo.versionCode.toLong()
        }
        if (archiveCode < currentVersionCode(context)) {
            return "Release ${release.tagName} has lower versionCode than installed build"
        }

        val installedInfo = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
        if (installedInfo != null) {
            val installedSigs = extractSignatureDigests(installedInfo)
            val archiveSigs = extractSignatureDigests(archiveInfo)
            if (installedSigs.isNotEmpty() && archiveSigs.isNotEmpty() &&
                installedSigs.intersect(archiveSigs).isEmpty()
            ) {
                return "Signing key changed — reinstall once via ADB to enable in-app updates"
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun extractSignatureDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo == null) {
                emptyArray()
            } else if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            info.signatures ?: emptyArray()
        }

        val md = MessageDigest.getInstance("SHA-256")
        return signatures.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun updatesDir(context: Context): File = File(context.cacheDir, "updates")

    private fun apkFileFor(context: Context, versionName: String): File {
        val safeVersion = versionName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(updatesDir(context), "glassdock-$safeVersion.apk")
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun updateState(newState: UpdateState) {
        currentState = newState
        mainHandler.post {
            listeners.forEach { it(newState) }
        }
    }
}
