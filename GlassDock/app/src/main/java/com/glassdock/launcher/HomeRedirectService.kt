package com.glassdock.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * TV-agnostic AccessibilityService that intercepts stock launcher appearances across
 * Fire OS, Android TV, Google TV, and OEM TV launchers and redirects back to Glass Dock,
 * and optionally intercepts configured remote buttons to fire local Home Assistant webhooks.
 */
class HomeRedirectService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val overlayActive = AtomicBoolean(false)

    private val keyInterceptor = KeyEventInterceptor(
        scheduler = object : KeyEventInterceptor.DelayScheduler {
            override fun schedule(delayMs: Long, action: () -> Unit): KeyEventInterceptor.Cancellable {
                val runnable = Runnable(action)
                handler.postDelayed(runnable, delayMs)
                return object : KeyEventInterceptor.Cancellable {
                    override fun cancel() {
                        handler.removeCallbacks(runnable)
                    }
                }
            }
        },
        onTrigger = { mapping ->
            WebhookDispatcher.dispatchAsync(mapping.webhookUrl)
        }
    )

    @Volatile
    private var stockLauncherPackages: Set<String> = KNOWN_STOCK_LAUNCHERS
    private var capturedDownKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private val lastNativeKeyEventMs = mutableMapOf<Int, Long>()
    private var volumeKeyMonitor: FireOsVolumeKeyMonitor? = null
    private var lastActivityUptimeMs: Long = SystemClock.uptimeMillis()

    private val verifyRedirect = Runnable {
        if (shouldVerifyRedirect()) {
            launchGlassDock()
        }
    }

    private val idleScreensaverCheck = Runnable {
        evaluateIdleScreensaver()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        stockLauncherPackages = resolveStockLauncherPackages()
        WebhookMappingStore.reload(this)
        startVolumeKeyMonitorIfPermitted()
        noteUserActivity()
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        lastNativeKeyEventMs[event.keyCode] = SystemClock.uptimeMillis()
        noteUserActivity()

        val captureListener = keyCaptureListener
        if (captureListener != null) {
            return handleKeyCaptureEvent(event, captureListener)
        }
        if (capturedDownKeyCode != KeyEvent.KEYCODE_UNKNOWN &&
            event.action == KeyEvent.ACTION_UP &&
            event.keyCode == capturedDownKeyCode
        ) {
            capturedDownKeyCode = KeyEvent.KEYCODE_UNKNOWN
            return true
        }

        return runCatching {
            val mappings = WebhookMappingStore.activeMappingsForKey(this, event.keyCode)
            if (mappings.isNotEmpty()) {
                return@runCatching keyInterceptor.handleKeyEvent(
                    action = event.action,
                    keyCode = event.keyCode,
                    repeatCount = event.repeatCount,
                    isCanceled = (event.flags and KeyEvent.FLAG_CANCELED) != 0,
                    mappings = mappings
                )
            }

            // The website viewer uses Menu to toggle pointer / D-pad mode, so let it through.
            if (isGlobalSettingsShortcutKey(event.keyCode) && !WebViewActivity.isVisible) {
                return@runCatching handleGlobalSettingsKey(event)
            }

            keyInterceptor.handleKeyEvent(
                action = event.action,
                keyCode = event.keyCode,
                repeatCount = event.repeatCount,
                isCanceled = (event.flags and KeyEvent.FLAG_CANCELED) != 0,
                mappings = emptyList()
            )
        }.getOrDefault(false)
    }

    private fun handleKeyCaptureEvent(event: KeyEvent, listener: (Int) -> Unit): Boolean {
        keyInterceptor.reset()
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.downTime < keyCaptureStartedAtMs.get() || event.repeatCount > 0) {
                return true
            }
            if (code == KeyEvent.KEYCODE_BACK ||
                code == KeyEvent.KEYCODE_HOME ||
                code == KeyEvent.KEYCODE_POWER ||
                code == KeyEvent.KEYCODE_UNKNOWN
            ) {
                return false
            }
            capturedDownKeyCode = code
            keyCaptureListener = null
            handler.post { listener(code) }
            return true
        }
        if (event.action == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_BACK) return false
            if (code == capturedDownKeyCode) {
                capturedDownKeyCode = KeyEvent.KEYCODE_UNKNOWN
            }
            return true
        }
        return false
    }

    private fun handleGlobalSettingsKey(event: KeyEvent): Boolean {
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    launchGlassDockSettings()
                }
                true
            }
            KeyEvent.ACTION_UP -> true
            else -> false
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isWindowStateEvent(event)) return
        noteUserActivity()
        if (isTemporarilyPaused()) return

        val pkg = event?.packageName?.toString() ?: return
        if (isStockScreensaver(pkg)) {
            if (ScreensaverPrefs.getTimeoutMs(this) > 0L &&
                !ScreensaverActivity.isRunning &&
                !ScreensaverPrefs.isMediaOrStreamingActive(this)
            ) {
                launchGlassDockScreensaver()
            }
            return
        }
        if (isPackageInstaller(pkg)) {
            overlayActive.set(true)
            handler.removeCallbacks(verifyRedirect)
            return
        }
        if (!isStockLauncher(pkg)) return

        handleStockLauncherEvent(event.className?.toString().orEmpty())
    }

    override fun onInterrupt() {
        handler.removeCallbacks(verifyRedirect)
        handler.removeCallbacks(idleScreensaverCheck)
        keyInterceptor.reset()
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        volumeKeyMonitor?.stop()
        volumeKeyMonitor = null
        handler.removeCallbacks(verifyRedirect)
        handler.removeCallbacks(idleScreensaverCheck)
        keyInterceptor.reset()
        super.onDestroy()
    }

    private fun startVolumeKeyMonitorIfPermitted() {
        if (volumeKeyMonitor == null) {
            volumeKeyMonitor = FireOsVolumeKeyMonitor(this) { action, keyCode, repeatCount ->
                handler.post {
                    handleFallbackVolumeKey(action, keyCode, repeatCount)
                }
            }
        }
        volumeKeyMonitor?.startIfPermitted()
    }

    private fun handleFallbackVolumeKey(action: Int, keyCode: Int, repeatCount: Int) {
        val lastNative = lastNativeKeyEventMs[keyCode] ?: 0L
        if (SystemClock.uptimeMillis() - lastNative < NATIVE_KEY_DEDUP_WINDOW_MS) {
            return
        }
        noteUserActivity()

        val captureListener = keyCaptureListener
        if (captureListener != null) {
            keyInterceptor.reset()
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                keyCaptureListener = null
                captureListener(keyCode)
            }
            return
        }

        runCatching {
            val mappings = WebhookMappingStore.activeMappingsForKey(this, keyCode)
            if (mappings.isNotEmpty()) {
                keyInterceptor.handleKeyEvent(
                    action = action,
                    keyCode = keyCode,
                    repeatCount = repeatCount,
                    isCanceled = false,
                    mappings = mappings
                )
            }
        }
    }

    private fun handleStockLauncherEvent(className: String) {
        if (isStockLauncherSettings(className)) {
            overlayActive.set(false)
            handler.removeCallbacks(verifyRedirect)
            launchGlassDockSettings()
            return
        }
        if (isAllowedOverlay(className)) {
            overlayActive.set(true)
            handler.removeCallbacks(verifyRedirect)
            return
        }
        overlayActive.set(false)
        launchGlassDock()
        scheduleVerificationChecks()
    }

    private fun scheduleVerificationChecks() {
        handler.removeCallbacks(verifyRedirect)
        handler.postDelayed(verifyRedirect, FIRST_VERIFY_DELAY_MS)
        handler.postDelayed(verifyRedirect, SECOND_VERIFY_DELAY_MS)
    }

    private fun shouldVerifyRedirect(): Boolean {
        if (overlayActive.get() || isTemporarilyPaused()) return false
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        return activePkg != null && isStockLauncher(activePkg)
    }

    private fun isWindowStateEvent(event: AccessibilityEvent?): Boolean {
        return event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
    }

    private fun isTemporarilyPaused(): Boolean {
        return SystemClock.elapsedRealtime() < pausedUntilMs.get()
    }

    private fun isStockLauncher(pkg: String): Boolean {
        return pkg != packageName && stockLauncherPackages.contains(pkg)
    }

    private fun isPackageInstaller(pkg: String): Boolean {
        return pkg.contains("packageinstaller", ignoreCase = true)
    }

    private fun isStockScreensaver(pkg: String): Boolean {
        return pkg in STOCK_SCREENSAVER_PACKAGES
    }

    private fun noteUserActivity() {
        lastActivityUptimeMs = SystemClock.uptimeMillis()
        scheduleIdleScreensaverCheck()
    }

    private fun scheduleIdleScreensaverCheck(delayOverrideMs: Long? = null) {
        handler.removeCallbacks(idleScreensaverCheck)
        val timeoutMs = ScreensaverPrefs.getTimeoutMs(this)
        if (timeoutMs <= 0L) return
        val delayMs = (delayOverrideMs ?: minOf(timeoutMs, IDLE_POLL_INTERVAL_MS))
            .coerceAtLeast(MIN_IDLE_CHECK_MS)
        handler.postDelayed(idleScreensaverCheck, delayMs)
    }

    private fun evaluateIdleScreensaver() {
        val timeoutMs = ScreensaverPrefs.getTimeoutMs(this)
        if (timeoutMs <= 0L) return

        if (!ScreensaverPrefs.isDeviceInteractive(this) ||
            ScreensaverActivity.isRunning ||
            keyCaptureListener != null
        ) {
            scheduleIdleScreensaverCheck(minOf(timeoutMs, IDLE_POLL_INTERVAL_MS))
            return
        }

        if (ScreensaverPrefs.isMediaOrStreamingActive(this)) {
            lastActivityUptimeMs = SystemClock.uptimeMillis()
            scheduleIdleScreensaverCheck(minOf(timeoutMs, IDLE_POLL_INTERVAL_MS))
            return
        }

        val elapsedMs = SystemClock.uptimeMillis() - lastActivityUptimeMs
        if (elapsedMs < timeoutMs) {
            val remainingMs = timeoutMs - elapsedMs
            scheduleIdleScreensaverCheck(minOf(remainingMs, IDLE_POLL_INTERVAL_MS))
            return
        }

        lastActivityUptimeMs = SystemClock.uptimeMillis()
        launchGlassDockScreensaver()
    }

    private fun launchGlassDockScreensaver() {
        val intent = Intent(this, ScreensaverActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        runCatching { startActivity(intent) }
    }

    private fun isAllowedOverlay(className: String): Boolean {
        return ALLOWED_OVERLAY_MARKERS.any { className.contains(it, ignoreCase = true) }
    }

    private fun resolveStockLauncherPackages(): Set<String> {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved =
            packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        val discovered = resolved.mapNotNull { info ->
            val act = info.activityInfo ?: return@mapNotNull null
            val pkg = act.packageName ?: return@mapNotNull null
            val cls = act.name.orEmpty()
            if (isExcludedHomeCandidate(pkg, cls)) null else pkg
        }.toSet()
        return (KNOWN_STOCK_LAUNCHERS + discovered) - packageName
    }

    private fun launchGlassDock() {
        val intent = Intent(this, HomeActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        startActivity(intent)
    }

    private fun launchGlassDockSettings() {
        val intent = Intent(this, SettingsHubActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        startActivity(intent)
    }

    companion object {
        private const val FIRST_VERIFY_DELAY_MS = 350L
        private const val SECOND_VERIFY_DELAY_MS = 850L
        private const val DEFAULT_PAUSE_MS = 3_000L
        private const val NATIVE_KEY_DEDUP_WINDOW_MS = 150L
        private const val IDLE_POLL_INTERVAL_MS = 30_000L
        private const val MIN_IDLE_CHECK_MS = 1_000L

        private val STOCK_SCREENSAVER_PACKAGES = setOf(
            "com.amazon.ftv.screensaver",
            "com.amazon.tv.ftvambient"
        )

        private val KNOWN_STOCK_LAUNCHERS = setOf(
            "com.amazon.tv.launcher",
            "com.amazon.firehomestarter",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher",
            "com.mitv.tvhome",
            "com.sony.dtv.homelauncher"
        )

        private val EXCLUDED_NON_LAUNCHER_PACKAGES = setOf(
            "com.amazon.tv.settings.v2",
            "com.android.tv.settings",
            "com.android.settings",
            "com.google.android.tv.settings"
        )

        private val STOCK_LAUNCHER_SETTINGS_CLASSES = listOf(
            "MainSettingsActivity",
            ".SettingsActivity"
        )

        private val ALLOWED_OVERLAY_MARKERS = listOf(
            "Setting",
            "Menu",
            "Dialog",
            "Overlay",
            "Quick",
            "Preferences",
            "Wifi",
            "Bluetooth",
            "Accessibility",
            "Install",
            "Permission"
        )

        private val pausedUntilMs = AtomicLong(0L)
        private val keyCaptureStartedAtMs = AtomicLong(0L)

        @Volatile
        private var keyCaptureListener: ((Int) -> Unit)? = null

        @Volatile
        private var activeInstance: HomeRedirectService? = null

        fun ensureVolumeMonitorStarted() {
            activeInstance?.startVolumeKeyMonitorIfPermitted()
        }

        fun refreshIdleScreensaverTimer() {
            val service = activeInstance ?: return
            service.handler.post {
                service.noteUserActivity()
            }
        }

        internal fun isExcludedHomeCandidate(packageName: String, className: String): Boolean {
            if (className.contains("FallbackHome", ignoreCase = true)) return true
            if (packageName in EXCLUDED_NON_LAUNCHER_PACKAGES) return true
            return packageName.contains(".settings", ignoreCase = true)
        }

        internal fun isStockLauncherSettings(className: String): Boolean {
            return STOCK_LAUNCHER_SETTINGS_CLASSES.any { marker ->
                className.endsWith(marker, ignoreCase = true) ||
                    className.contains(marker, ignoreCase = true)
            }
        }

        internal fun isGlobalSettingsShortcutKey(keyCode: Int): Boolean {
            return keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS
        }

        /**
         * Temporarily suspends Home redirection (e.g., when opening a system Settings
         * screen or launching the system APK package installer).
         *
         * @param durationMs Duration in milliseconds to pause redirection.
         */
        fun pauseRedirectTemporarily(durationMs: Long = DEFAULT_PAUSE_MS) {
            val targetUntil = SystemClock.elapsedRealtime() + durationMs.coerceAtLeast(0L)
            pausedUntilMs.accumulateAndGet(targetUntil, ::maxOf)
        }

        /**
         * Captures the next hardware remote key directly inside AccessibilityService.onKeyEvent
         * (including system-level keys such as VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE, and SETTINGS)
         * while SettingsHubActivity's Bind Key dialog is open.
         */
        fun startKeyCapture(onCaptured: (Int) -> Unit) {
            keyCaptureStartedAtMs.set(SystemClock.uptimeMillis())
            keyCaptureListener = onCaptured
        }

        fun stopKeyCapture() {
            keyCaptureListener = null
        }
    }
}
