package com.glassdock.remote

import android.content.Context
import java.io.File

/**
 * Runs the same steps as Glass Dock's install.ps1 from the phone, over the existing ADB
 * connection. Call [run] from a background thread; [log] lines are posted by the caller.
 */
object FireTvSetup {

    private const val SERVICE_COMPONENT =
        "com.glassdock.launcher/com.glassdock.launcher.HomeRedirectService"

    /** Streaming apps that stay free to run in the background (opens fast, keeps sessions). */
    val KEEP_BACKGROUND = listOf(
        "com.netflix.ninja",
        "com.disney.disneyplus",
        "com.amazon.firetv.youtube"
    )

    val RESTRICT_BACKGROUND = listOf(
        "com.amazon.firebat",
        "com.amazon.venezia",
        "com.amazon.ceviche",
        "com.amazon.prism.android.service",
        "com.amazon.whisperlink.core.android",
        "com.amazon.vizzini",
        "com.amazon.neo.minerva",
        "com.amazon.device.telemetry.emitter"
    )

    val OTA_PACKAGES = listOf(
        "com.amazon.device.software.ota",
        "com.amazon.device.software.ota.override",
        "com.amazon.settings.systemupdates"
    )

    val DISABLE = OTA_PACKAGES + listOf(
        // Telemetry, ads, ACR & diagnostics
        "com.amazon.tv.acr",
        "com.amazon.ftvads.deeplinking",
        "com.amazon.hybridadidservice",
        "com.amazon.advertisingidsettings",
        "com.amazon.media.recommendations",
        "com.amazon.dp.logger",
        "com.amazon.perfcollection",
        "com.amazon.perfc",
        "com.amazon.wirelessmetrics.service",
        "com.amazon.device.crashmanager",
        "com.amazon.device.logmanager",
        "com.amazon.device.metrics",
        "com.amazon.tcomm",
        "com.amazon.client.metrics",
        // Alexa voice & background services
        "com.amazon.vizzini",
        "com.amazon.alexamediaplayer.runtime.ftv",
        "com.amazon.tv.alexanotifications",
        "com.amazon.tv.alexaalerts",
        "com.amazon.alexadirectivebrokerservice",
        "com.amazon.alexa.datastore.app",
        // Built-in Amazon & pre-installed bloatware
        "com.amazon.imdb.tv.android.app",
        "com.amazon.bueller.music",
        "com.amazon.bueller.photos",
        "com.amazon.ags.app",
        "com.amazon.amazonshop",
        "com.amazon.hedwig",
        "com.amazon.luna",
        "com.amazon.gamehub",
        "com.amazon.minitv.android.app",
        "com.amazon.shoptv.client",
        "com.amazon.shoptv.firetv.client",
        "com.amazon.cloud9",
        "com.amazon.tv.livetv",
        "com.amazon.smarthomemapviewapp",
        "com.amazon.spotify.mediabrowserservice",
        "com.amazon.sneakpeek",
        "com.amazon.tv.ftvambient",
        "com.amazon.tmm.tutorial",
        "com.amazon.storm.lightning.tutorial",
        "com.amazon.tv.releasenotes"
    )

    val UPDATE_BLOCK_DOMAINS = listOf(
        "softwareupdates.amazon.com",
        "updates.amazon.com",
        "prod.ota-cloudfront.net",
        "d1s31zyz7dcc2d.cloudfront.net",
        "amzdigital-a.akamaihd.net",
        "amzdigitaldownloads.edgesuite.net"
    )

    /**
     * @param fullSetup true: debloat + install + reboot. false: install/update Glass Dock only.
     * @return true if Glass Dock was installed and configured.
     */
    fun run(context: Context, fullSetup: Boolean, log: (String) -> Unit): Boolean {
        val manufacturer = sh("getprop ro.product.manufacturer")?.trim().orEmpty()
        val isFireTv = manufacturer.equals("Amazon", ignoreCase = true) ||
            ok("pm path com.amazon.tv.settings.v2")
        log("Connected to ${manufacturer.ifBlank { "device" }} (Fire TV: $isFireTv)")

        if (fullSetup) {
            log("Speeding up animations (0.5x)…")
            listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
                .forEach { sh("settings put global $it 0.5") }

            if (isFireTv) {
                log("Keeping Netflix, Disney+ and YouTube free to run in the background…")
                KEEP_BACKGROUND.forEach { sh("cmd appops set $it RUN_IN_BACKGROUND allow") }

                log("Restricting Amazon background services…")
                RESTRICT_BACKGROUND.forEach { sh("cmd appops set $it RUN_IN_BACKGROUND ignore") }

                log("Disabling updates, telemetry, Alexa and bloatware…")
                var disabled = 0
                val refused = mutableListOf<String>()
                DISABLE.forEach { pkg ->
                    val out = sh("pm disable-user --user 0 $pkg 2>&1").orEmpty()
                    when {
                        out.contains("new state: disabled", ignoreCase = true) -> disabled++
                        out.contains("Unknown package", ignoreCase = true) -> Unit
                        else -> refused += pkg
                    }
                }
                log("  $disabled disabled, ${refused.size} protected/refused by Fire OS")
                if (refused.any { it in OTA_PACKAGES }) {
                    log("  ⚠ Fire OS refused to disable the system updater — block updates on your router (see below).")
                }
            }

            log("Trimming app caches…")
            sh("pm trim-caches 1G")
        }

        if (!installGlassDock(context, log)) return false

        log("Making Glass Dock the home screen and granting permissions…")
        listOf(
            "cmd package set-home-activity com.glassdock.launcher/.HomeActivity",
            "appops set com.glassdock.launcher SYSTEM_ALERT_WINDOW allow",
            "appops set com.glassdock.launcher REQUEST_INSTALL_PACKAGES allow",
            "pm grant com.glassdock.launcher android.permission.READ_LOGS",
            "dumpsys deviceidle whitelist +com.glassdock.launcher",
            "am set-standby-bucket com.glassdock.launcher active"
        ).forEach { sh("$it 2>&1") }

        val existing = sh("settings get secure enabled_accessibility_services")?.trim().orEmpty()
        val services = when {
            existing.isEmpty() || existing == "null" -> SERVICE_COMPONENT
            existing.split(':').contains(SERVICE_COMPONENT) -> existing
            else -> "$existing:$SERVICE_COMPONENT"
        }
        sh("settings put secure accessibility_enabled 1")
        sh("settings put secure enabled_accessibility_services ${Commands.shellQuote(services)}")
        log("Home button redirect enabled.")

        if (fullSetup) {
            checkUpdateBlock(log)
            log("Rebooting the TV. ADB stays on — reconnect in about a minute.")
            sh("reboot")
            TvConnection.forgetAfterReboot()
        }
        log("✓ Done.")
        return true
    }

    /** Logs whether the Fire OS updater is disabled; returns true if it is. */
    fun checkUpdateBlock(log: (String) -> Unit): Boolean {
        val updater = "package:com.amazon.device.software.ota"
        fun listed(flags: String): Boolean? =
            sh("pm list packages $flags")?.lines()?.any { it.trim() == updater }
        val enabled = listed("-e") ?: run {
            log("Couldn't read the package list.")
            return false
        }
        val installed = listed("-u") ?: enabled
        when {
            enabled -> {
                log("⚠ System updates are still ON (Fire OS protects the updater on this model).")
                log("  Block these on your router / Pi-hole / AdGuard DNS:")
                UPDATE_BLOCK_DOMAINS.forEach { log("    $it") }
            }
            installed -> log("✓ System updates are disabled on the TV.")
            else -> log("✓ No Amazon system updater on this device, so there's nothing to block.")
        }
        return !enabled
    }

    private fun installGlassDock(context: Context, log: (String) -> Unit): Boolean {
        val apk = File(context.cacheDir, "glassdock.apk")
        try {
            context.assets.open("glassdock.apk").use { input ->
                apk.outputStream().use { input.copyTo(it) }
            }
        } catch (e: Exception) {
            log("✗ This build of Glass Remote doesn't include the Glass Dock APK.")
            return false
        }

        log("Installing Glass Dock (${apk.length() / 1024} KB)…")
        var result = TvConnection.installBlocking(apk, "-r")
        if (result.isFailure) {
            log("  In-place upgrade failed (${result.exceptionOrNull()?.message}). Reinstalling cleanly…")
            sh("pm uninstall com.glassdock.launcher")
            result = TvConnection.installBlocking(apk)
        }
        apk.delete()
        return if (result.isSuccess) {
            log("✓ Glass Dock installed.")
            true
        } else {
            log("✗ Install failed: ${result.exceptionOrNull()?.message}")
            false
        }
    }

    private fun sh(command: String): String? = TvConnection.runBlocking(command).getOrNull()?.allOutput

    private fun ok(command: String): Boolean = TvConnection.runBlocking(command).getOrNull()?.exitCode == 0
}
