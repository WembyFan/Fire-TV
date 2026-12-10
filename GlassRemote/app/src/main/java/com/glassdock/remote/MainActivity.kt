package com.glassdock.remote

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Glass Remote: Fire TV remote, touchpad, keyboard, app launcher, link sender and Glass Dock
 * setup, all over ADB on Wi-Fi.
 */
class MainActivity : Activity() {

    private enum class Tab(val label: String) {
        REMOTE("Remote"), KEYBOARD("Keyboard"), APPS("Apps"), LINKS("Links"), SETUP("Setup")
    }

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var hostInput: EditText
    private lateinit var connectButton: TextView
    private val tabButtons = mutableMapOf<Tab, TextView>()
    private val tabViews = mutableMapOf<Tab, View>()
    private var currentTab = Tab.REMOTE

    private lateinit var setupLog: TextView
    private val setupButtons = mutableListOf<TextView>()
    private var setupRunning = false

    private val stateListener: (TvState) -> Unit = ::renderState

    private lateinit var dpadView: View
    private lateinit var touchpad: TouchpadView
    private lateinit var modeButtons: Pair<TextView, TextView>
    private lateinit var sleepTimerText: TextView
    private lateinit var remoteHint: TextView
    private var sleepTimerSecondsLeft: Int? = null

    private lateinit var appsGrid: LinearLayout
    private lateinit var appsStatus: TextView
    private var appsLoading = false
    private var appsLoadedThisSession = false

    private var pendingBackupJson: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildRoot())
        selectTab(Tab.REMOTE)
        requestPermissionsIfNeeded()

        val saved = TvConnection.savedHost(this)
        if (saved != null) {
            hostInput.setText(saved)
            if (TvConnection.state is TvState.Disconnected) TvConnection.connect(this, saved)
        }
    }

    override fun onStart() {
        super.onStart()
        isVisible = true
        TvConnection.addListener(stateListener)
        PointerLink.onActiveChanged = { active -> touchpad.pointerMode = active }
        touchpad.pointerMode = PointerLink.isActive
    }

    override fun onStop() {
        isVisible = false
        TvConnection.removeListener(stateListener)
        PointerLink.onActiveChanged = null
        super.onStop()
    }

    /** While the Remote tab is open, the phone's volume buttons control the TV (unless turned off). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isVolume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (isVolume && currentTab == Tab.REMOTE && TvConnection.isConnected && AppPrefs.volumeKeys(this)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                TvConnection.pressKey(if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) Keys.VOLUME_UP else Keys.VOLUME_DOWN)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------------ layout

    private fun buildRoot(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        // Android 15+ draws edge-to-edge: keep our margins and add the status/nav bar and
        // keyboard insets on top of them.
        setOnApplyWindowInsetsListener { view, insets ->
            val (left, top, right, bottom) = if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                listOf(i.left, i.top, i.right, i.bottom)
            } else {
                @Suppress("DEPRECATION")
                listOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            view.setPadding(dp(18) + left, dp(14) + top, dp(18) + right, dp(8) + bottom)
            insets
        }

        addView(buildConnectionCard(), Ui.matchWidth(context))
        addView(buildTabBar(), Ui.matchWidth(context, 12))

        val content = FrameLayout(context)
        Tab.entries.forEach { tab ->
            val view = when (tab) {
                Tab.REMOTE -> buildRemoteTab()
                Tab.KEYBOARD -> buildKeyboardTab()
                Tab.APPS -> buildAppsTab()
                Tab.LINKS -> buildLinksTab()
                Tab.SETUP -> buildSetupTab()
            }
            tabViews[tab] = view
            content.addView(view, FrameLayout.LayoutParams(-1, -1))
        }
        addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
    }

    private fun buildConnectionCard(): View = Ui.vertical(this).apply {
        background = Ui.card(context)
        setPadding(dp(16), dp(14), dp(16), dp(14))

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(Ui.title(context, "Glass Remote", 19f), LinearLayout.LayoutParams(0, -2, 1f))
        statusDot = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.GRAY) }
        }
        header.addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)))
        addView(header)

        statusText = Ui.body(context, "Not connected", 13f)
        addView(statusText, Ui.matchWidth(context, 6))

        hostInput = Ui.field(context, "TV IP address, e.g. 192.168.1.50", uri = true).apply {
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ -> connectNow(); true }
        }
        connectButton = Ui.button(context, "Connect", primary = true) { connectNow() }
        val findButton = Ui.button(context, "Find") { findTvs() }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(hostInput, LinearLayout.LayoutParams(0, -2, 1f))
            addView(connectButton, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(findButton, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        addView(row, Ui.matchWidth(context, 10))
    }

    private fun buildTabBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        Tab.entries.forEachIndexed { index, tab ->
            val button = TextView(context).apply {
                text = tab.label
                textSize = 12.5f
                maxLines = 1
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { selectTab(tab) }
            }
            tabButtons[tab] = button
            addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(4) })
        }
    }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        tabViews.forEach { (t, v) -> v.visibility = if (t == tab) View.VISIBLE else View.GONE }
        tabButtons.forEach { (t, b) ->
            val selected = t == tab
            b.setTextColor(if (selected) Color.parseColor("#04121F") else Ui.SUBTLE)
            b.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (selected) Ui.ACCENT else Color.parseColor("#FF111A2B"))
            }
        }
        if (tab == Tab.APPS && !appsLoadedThisSession) refreshApps()
        currentFocus?.let { focused ->
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(focused.windowToken, 0)
            // A text box on a hidden tab would otherwise keep (and re-open) the keyboard.
            focused.clearFocus()
        }
    }

    // ------------------------------------------------------------------ remote tab

    private fun buildRemoteTab(): View = scroll(Ui.vertical(this).apply {
        gravity = Gravity.CENTER_HORIZONTAL

        addView(keyRow(
            key("Power", 58, 12f) { showPowerMenu() },
            key("⌂", 58, 22f) { TvConnection.pressKey(Keys.HOME) },
            key("↩", 58, 22f) { TvConnection.pressKey(Keys.BACK) },
            key("☰", 58, 20f) { TvConnection.pressKey(Keys.MENU) }
        ), Ui.matchWidth(context, 6))

        sleepTimerText = Ui.body(context, "", 12.5f, Ui.WARN).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setOnClickListener { confirmCancelSleepTimer() }
        }
        addView(sleepTimerText, Ui.matchWidth(context, 8))

        val buttonsMode = modeChip("Buttons") { setTouchpadMode(false) }
        val touchpadMode = modeChip("Touchpad") { setTouchpadMode(true) }
        modeButtons = buttonsMode to touchpadMode
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(buttonsMode, LinearLayout.LayoutParams(dp(110), -2))
            addView(touchpadMode, LinearLayout.LayoutParams(dp(110), -2).apply { marginStart = dp(8) })
        }, Ui.matchWidth(context, 12))

        val pad = FrameLayout(context)
        dpadView = buildDpad()
        pad.addView(dpadView, FrameLayout.LayoutParams(dp(276), dp(276), Gravity.CENTER))
        touchpad = TouchpadView(context, touchpadListener)
        pad.addView(touchpad, FrameLayout.LayoutParams(-1, dp(276)))
        addView(pad, LinearLayout.LayoutParams(-1, dp(276)).apply { topMargin = dp(12) })
        applyTouchpadMode(AppPrefs.touchpadMode(context))

        addView(keyRow(
            key("◀◀", 64, 16f, round = false, repeat = true) { TvConnection.pressKey(Keys.MEDIA_REWIND) },
            key("▶❚❚", 64, 16f, round = false) { TvConnection.pressKey(Keys.MEDIA_PLAY_PAUSE) },
            key("▶▶", 64, 16f, round = false, repeat = true) { TvConnection.pressKey(Keys.MEDIA_FAST_FORWARD) }
        ), Ui.matchWidth(context, 18))

        addView(keyRow(
            key("Vol −", 64, 14f, round = false, repeat = true) { TvConnection.pressKey(Keys.VOLUME_DOWN) },
            key("Mute", 64, 14f, round = false) { TvConnection.pressKey(Keys.VOLUME_MUTE) },
            key("Vol +", 64, 14f, round = false, repeat = true) { TvConnection.pressKey(Keys.VOLUME_UP) }
        ), Ui.matchWidth(context, 10))

        remoteHint = Ui.body(context, "", 12f).apply { gravity = Gravity.CENTER }
        addView(remoteHint, Ui.matchWidth(context, 16))
        updateRemoteHint()
    })

    private fun updateRemoteHint() {
        val volume = if (AppPrefs.volumeKeys(this)) "Your phone's volume buttons also control the TV while this tab is open. " else ""
        val pad = if (AppPrefs.touchpadMode(this)) {
            "In Glass Dock's website viewer the touchpad moves the pointer; elsewhere, swipe to move."
        } else {
            "Hold arrows to scroll."
        }
        remoteHint.text = volume + pad
    }

    private fun modeChip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(8))
        setOnClickListener { onClick() }
    }

    private fun setTouchpadMode(on: Boolean) {
        AppPrefs.setTouchpadMode(this, on)
        applyTouchpadMode(on)
        updateRemoteHint()
    }

    private fun applyTouchpadMode(on: Boolean) {
        dpadView.visibility = if (on) View.GONE else View.VISIBLE
        touchpad.visibility = if (on) View.VISIBLE else View.GONE
        listOf(modeButtons.first to !on, modeButtons.second to on).forEach { (chip, selected) ->
            chip.setTextColor(if (selected) Color.parseColor("#04121F") else Ui.SUBTLE)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(if (selected) Ui.ACCENT else Color.parseColor("#FF111A2B"))
            }
        }
        if (on) PointerLink.probe()
    }

    private val touchpadListener = object : TouchpadView.Listener {
        override fun onTouchpadTouched() {
            if (!TvConnection.isConnected) notConnectedToast() else PointerLink.probe()
        }
        override fun onSwipe(keyCode: Int) {
            if (TvConnection.isConnected) TvConnection.pressKey(keyCode)
        }
        override fun onTap() {
            if (TvConnection.isConnected) TvConnection.pressKey(Keys.DPAD_CENTER)
        }
        override fun onPointerMove(dxDp: Float, dyDp: Float) = PointerLink.move(dxDp, dyDp)
        override fun onPointerScroll(dxDp: Float, dyDp: Float) = PointerLink.scroll(dxDp, dyDp)
        override fun onPointerClick() = PointerLink.click()
    }

    // ------------------------------------------------------------------ power & sleep timer

    private fun showPowerMenu() {
        val timerRunning = sleepTimerSecondsLeft != null
        val options = mutableListOf(
            "Sleep now" to { TvConnection.pressKey(Keys.SLEEP) },
            "Wake up" to { TvConnection.pressKey(Keys.WAKEUP) },
            "Sleep in 30 minutes" to { startSleepTimer(30) },
            "Sleep in 1 hour" to { startSleepTimer(60) },
            "Sleep in 90 minutes" to { startSleepTimer(90) },
            "Sleep in 2 hours" to { startSleepTimer(120) }
        )
        if (timerRunning) options += "Cancel sleep timer" to { cancelSleepTimer() }
        options += "Power button (TV's own menu)" to { TvConnection.pressKey(Keys.POWER) }
        AlertDialog.Builder(this)
            .setTitle("Power")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun startSleepTimer(minutes: Int) {
        TvConnection.run(Commands.sleepTimerStartCommand(minutes)) { result ->
            if (result.getOrNull()?.output?.contains("ok") == true) {
                Toast.makeText(this, "The TV will go to sleep in ${formatDuration(minutes * 60)}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Couldn't set the sleep timer", Toast.LENGTH_SHORT).show()
            }
            refreshSleepTimer()
        }
    }

    private fun confirmCancelSleepTimer() {
        AlertDialog.Builder(this)
            .setMessage("Cancel the sleep timer?")
            .setPositiveButton("Cancel timer") { _, _ -> cancelSleepTimer() }
            .setNegativeButton("Keep it", null)
            .show()
    }

    private fun cancelSleepTimer() {
        TvConnection.run(Commands.sleepTimerCancelCommand()) {
            Toast.makeText(this, "Sleep timer cancelled", Toast.LENGTH_SHORT).show()
            refreshSleepTimer()
        }
    }

    private fun refreshSleepTimer() {
        if (!TvConnection.isConnected) return showSleepTimer(null)
        TvConnection.run(Commands.sleepTimerStatusCommand()) { result ->
            showSleepTimer(result.getOrNull()?.output?.let(Commands::parseSleepTimerStatus))
        }
    }

    private fun showSleepTimer(secondsLeft: Int?) {
        sleepTimerSecondsLeft = secondsLeft
        if (secondsLeft == null) {
            sleepTimerText.visibility = View.GONE
            return
        }
        val at = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
            .format(java.util.Date(System.currentTimeMillis() + secondsLeft * 1000L))
        sleepTimerText.text = "Sleep timer: the TV sleeps at $at (in ${formatDuration(secondsLeft)}). Tap to cancel."
        sleepTimerText.visibility = View.VISIBLE
    }

    private fun formatDuration(seconds: Int): String {
        val minutes = (seconds + 59) / 60
        return when {
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0 -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
    }

    private fun buildDpad(): View = FrameLayout(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#B30D1422"))
            setStroke(dp(1), Color.parseColor("#22FFFFFF"))
        }
        fun place(view: View, gravity: Int, size: Int) =
            addView(view, FrameLayout.LayoutParams(dp(size), dp(size), gravity).apply { setMargins(dp(10), dp(10), dp(10), dp(10)) })

        place(key("▲", 74, 22f, repeat = true) { TvConnection.pressKey(Keys.DPAD_UP) }, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 74)
        place(key("▼", 74, 22f, repeat = true) { TvConnection.pressKey(Keys.DPAD_DOWN) }, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 74)
        place(key("◀", 74, 22f, repeat = true) { TvConnection.pressKey(Keys.DPAD_LEFT) }, Gravity.START or Gravity.CENTER_VERTICAL, 74)
        place(key("▶", 74, 22f, repeat = true) { TvConnection.pressKey(Keys.DPAD_RIGHT) }, Gravity.END or Gravity.CENTER_VERTICAL, 74)
        place(key("OK", 92, 20f) { TvConnection.pressKey(Keys.DPAD_CENTER) }, Gravity.CENTER, 92)
    }

    private fun key(
        label: String,
        sizeDp: Int,
        textSp: Float,
        round: Boolean = true,
        repeat: Boolean = false,
        onPress: () -> Unit
    ): TextView = Ui.remoteKey(this, label, sizeDp, textSp, round, repeat) {
        if (TvConnection.isConnected) onPress() else notConnectedToast()
    }

    private fun keyRow(vararg keys: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        keys.forEachIndexed { index, k ->
            val lp = k.layoutParams as LinearLayout.LayoutParams
            if (index > 0) lp.marginStart = dp(16)
            addView(k, lp)
        }
    }

    // ------------------------------------------------------------------ keyboard tab

    private fun buildKeyboardTab(): View = scroll(Ui.vertical(this).apply {
        addView(Ui.title(context, "Type on the TV"))
        addView(Ui.body(context, "First select a text box on the TV (search, a website's address bar…), then type here. Letters, numbers and symbols work; emoji and accented letters can't be typed on Fire TV."), Ui.matchWidth(context, 6))

        val liveSwitch = Switch(context).apply {
            text = "Live typing (each letter appears on the TV as you type)"
            setTextColor(Ui.TEXT)
            textSize = 13.5f
            isChecked = true
        }
        addView(liveSwitch, Ui.matchWidth(context, 14))

        val input = Ui.field(context, "Type here…", multiLine = false).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        addView(input, Ui.matchWidth(context, 10))

        // Live typing: send only what changed since the last edit.
        var lastSent = ""
        var suppress = false
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppress || !liveSwitch.isChecked || !TvConnection.isConnected) return
                val now = s?.toString().orEmpty()
                val common = lastSent.commonPrefixWith(now).length
                TvConnection.deleteChars(lastSent.length - common)
                val added = now.substring(common)
                if (added.isNotEmpty()) TvConnection.typeText(added)
                lastSent = now
            }
        })
        fun clearLocal() {
            suppress = true
            input.setText("")
            suppress = false
            lastSent = ""
        }
        fun sendAll() {
            if (!TvConnection.isConnected) return notConnectedToast()
            val text = input.text.toString()
            if (!liveSwitch.isChecked && text.isNotEmpty()) TvConnection.typeText(text)
            TvConnection.pressKey(Keys.ENTER)
            clearLocal()
        }
        input.setOnEditorActionListener { _, _, _ -> sendAll(); true }
        liveSwitch.setOnCheckedChangeListener { _, _ -> lastSent = input.text.toString() }

        addView(Ui.row(context, 8,
            Ui.button(context, "Send + Enter", primary = true) { sendAll() },
            Ui.button(context, "⌫ Delete") {
                if (TvConnection.isConnected) TvConnection.pressKey(Keys.DEL) else notConnectedToast()
            }
        ), Ui.matchWidth(context, 12))
        addView(Ui.row(context, 8,
            Ui.button(context, "↵ Enter") {
                if (TvConnection.isConnected) TvConnection.pressKey(Keys.ENTER) else notConnectedToast()
            },
            Ui.button(context, "Clear TV box") {
                if (!TvConnection.isConnected) return@button notConnectedToast()
                TvConnection.deleteChars(80)
                clearLocal()
            }
        ), Ui.matchWidth(context, 8))
    })

    // ------------------------------------------------------------------ apps tab

    private fun buildAppsTab(): View = scroll(Ui.vertical(this).apply {
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(Ui.title(context, "Apps on your TV"), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Ui.button(context, "Refresh") { refreshApps() })
        addView(header)
        appsStatus = Ui.body(context, "Tap an app to open it on the TV.")
        addView(appsStatus, Ui.matchWidth(context, 6))
        appsGrid = Ui.vertical(context)
        addView(appsGrid, Ui.matchWidth(context, 12))
        showApps(TvApps.cached(context))
    })

    private fun refreshApps() {
        if (appsLoading) return
        if (!TvConnection.isConnected) {
            appsStatus.text = "Connect to your TV to see its apps."
            return
        }
        appsLoading = true
        appsStatus.text = "Getting the list from your TV…"
        Thread({
            val result = TvApps.refreshBlocking(applicationContext)
            runOnUiThread {
                appsLoading = false
                result.onSuccess {
                    appsLoadedThisSession = true
                    appsStatus.text = "Tap an app to open it on the TV."
                    showApps(it)
                }.onFailure {
                    appsStatus.text = if (TvConnection.state.let { s -> s is TvState.Connected && !s.hasGlassDock }) {
                        "The app list comes from Glass Dock. Install it from the Setup tab."
                    } else {
                        it.message ?: "Couldn't get the app list"
                    }
                }
            }
        }, "tv-apps").start()
    }

    private fun showApps(apps: List<TvApp>) {
        appsGrid.removeAllViews()
        val (installed, websites) = apps.partition { it.component != null }
        addAppRows(installed)
        if (websites.isNotEmpty()) {
            appsGrid.addView(Ui.title(this, "Pinned websites", 16f), Ui.matchWidth(this, 18))
            addAppRows(websites)
        }
    }

    private fun addAppRows(apps: List<TvApp>) {
        apps.chunked(4).forEach { rowApps ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun cell() = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
            rowApps.forEach { app -> row.addView(appTile(app), cell()) }
            repeat(4 - rowApps.size) { row.addView(View(this), cell()) }
            appsGrid.addView(row, Ui.matchWidth(this, 8))
        }
    }

    private fun appTile(app: TvApp): View = Ui.vertical(this).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(4), dp(8), dp(4), dp(8))
        background = Ui.card(context, 14)
        val icon = app.icon()
        if (icon != null) {
            addView(ImageView(context).apply { setImageBitmap(icon) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        } else {
            addView(TextView(context).apply {
                text = if (app.url != null) "🌐" else app.label.take(1).uppercase()
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Ui.TEXT)
                background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.parseColor("#FF1B2436")) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        addView(TextView(context).apply {
            text = app.label
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(Ui.TEXT)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, Ui.matchWidth(context, 6))
        isClickable = true
        setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            openTvApp(app)
        }
    }

    private fun openTvApp(app: TvApp) {
        if (!TvConnection.isConnected) return notConnectedToast()
        val url = app.url
        if (url != null) {
            LinkSender.send(this, url, pin = false, title = app.label) { }
            return
        }
        val component = app.component ?: return
        TvConnection.run(Commands.launchAppCommand(component)) { result ->
            val output = result.getOrNull()?.allOutput.orEmpty()
            val ok = result.isSuccess && !output.contains("Error")
            Toast.makeText(this, if (ok) "Opening ${app.label}" else "${app.label} didn't open. Tap Refresh and try again.", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------ links tab

    private fun buildLinksTab(): View = scroll(Ui.vertical(this).apply {
        addView(Ui.title(context, "Send a link to the TV"))
        addView(Ui.body(context, "Tip: in Chrome or any app, tap Share → \"Send to TV\" to do this without copying the link."), Ui.matchWidth(context, 6))

        val urlInput = Ui.field(context, "Web address, e.g. bbc.co.uk/news", uri = true)
        val nameInput = Ui.field(context, "Name for the Home tile (optional)")
        addView(urlInput, Ui.matchWidth(context, 14))
        addView(nameInput, Ui.matchWidth(context, 8))

        fun send(pin: Boolean) {
            val url = Commands.normalizeUrl(urlInput.text.toString())
            if (url == null) {
                Toast.makeText(context, "Enter a valid web address", Toast.LENGTH_SHORT).show()
                return
            }
            LinkSender.send(this@MainActivity, url, pin, nameInput.text.toString()) { ok ->
                if (ok && pin) nameInput.setText("")
            }
        }
        addView(Ui.row(context, 8,
            Ui.button(context, "Open on TV", primary = true) { send(pin = false) },
            Ui.button(context, "Pin to TV Home") { send(pin = true) }
        ), Ui.matchWidth(context, 14))
    })

    // ------------------------------------------------------------------ setup tab

    private fun buildSetupTab(): View = scroll(Ui.vertical(this).apply {
        addView(Ui.title(context, "Set up this Fire TV"))
        addView(Ui.body(context,
            "Full setup installs Glass Dock as your home screen and debloats the TV, exactly like the PC installer:\n" +
                "• disables Amazon system updates, ads, telemetry, Alexa and pre-installed extras\n" +
                "• restricts Amazon background services (Netflix, Disney+ and YouTube stay unrestricted)\n" +
                "• speeds up animations, then restarts the TV\n" +
                "ADB stays on so this app keeps working. Undo a disabled app with \"pm enable <package>\", or factory reset to undo everything."
        ), Ui.matchWidth(context, 6))

        val full = Ui.button(context, "Run full setup", primary = true) { confirmFullSetup() }
        val update = Ui.button(context, "Install / update Glass Dock only") { runSetup(fullSetup = false) }
        val check = Ui.button(context, "Check that updates are blocked") { runCheck() }
        setupButtons += listOf(full, update, check)
        addView(full, Ui.matchWidth(context, 14))
        addView(update, Ui.matchWidth(context, 8))
        addView(check, Ui.matchWidth(context, 8))

        setupLog = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(Ui.TEXT)
            setTextIsSelectable(true)
            background = Ui.card(context, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            text = "Setup log appears here."
        }
        addView(setupLog, Ui.matchWidth(context, 14))

        addView(Ui.title(context, "Back up Glass Dock", 17f), Ui.matchWidth(context, 26))
        addView(Ui.body(context,
            "Saves your Home layout, pinned websites, screensaver, weather and remote-button settings to a file on this phone. " +
                "After a factory reset, run setup again, then restore."
        ), Ui.matchWidth(context, 6))
        addView(Ui.row(context, 8,
            Ui.button(context, "Back up") { startBackup() },
            Ui.button(context, "Restore") { pickBackupToRestore() }
        ), Ui.matchWidth(context, 12))

        addView(Ui.title(context, "This phone", 17f), Ui.matchWidth(context, 26))
        addView(settingSwitch(
            "Remote in notifications",
            "Buttons in the pull-down shade and on the lock screen while connected. Hides after 30 minutes unused.",
            AppPrefs.notificationRemote(context)
        ) { on ->
            AppPrefs.setNotificationRemote(this@MainActivity, on)
            if (on) {
                requestNotificationPermissionIfNeeded()
                RemoteService.start(this@MainActivity)
            } else {
                RemoteService.stop(this@MainActivity)
            }
        }, Ui.matchWidth(context, 10))
        addView(settingSwitch(
            "Volume buttons control the TV",
            "Only while the Remote tab is open. Turn off to keep them for the phone.",
            AppPrefs.volumeKeys(context)
        ) { on ->
            AppPrefs.setVolumeKeys(this@MainActivity, on)
            updateRemoteHint()
        }, Ui.matchWidth(context, 10))
        addView(Ui.body(context,
            "Quick Settings tiles: pull down the shade, tap the edit (pencil) button and drag \"TV play/pause\" or \"TV sleep\" into your tiles.",
            12.5f
        ), Ui.matchWidth(context, 12))
    })

    private fun settingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit): View =
        Ui.vertical(this).apply {
            background = Ui.card(context, 14)
            setPadding(dp(14), dp(10), dp(14), dp(12))
            addView(Switch(context).apply {
                text = title
                textSize = 14.5f
                setTextColor(Ui.TEXT)
                isChecked = checked
                setOnCheckedChangeListener { _, on -> onChange(on) }
            }, Ui.matchWidth(context))
            addView(Ui.body(context, detail, 12.5f), Ui.matchWidth(context, 2))
        }

    private fun confirmFullSetup() {
        AlertDialog.Builder(this)
            .setTitle("Run full setup?")
            .setMessage("This disables Amazon system updates and about 45 Amazon apps/services, installs Glass Dock as the home screen and restarts the TV. It can be undone app-by-app or with a factory reset.")
            .setPositiveButton("Run setup") { _, _ -> runSetup(fullSetup = true) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runSetup(fullSetup: Boolean) = runInBackground { log ->
        FireTvSetup.run(applicationContext, fullSetup, log)
    }

    private fun runCheck() = runInBackground { log -> FireTvSetup.checkUpdateBlock(log) }

    private fun runInBackground(task: ((String) -> Unit) -> Unit) {
        if (setupRunning) return
        if (!TvConnection.isConnected) return notConnectedToast()
        setupRunning = true
        setupButtons.forEach { it.isEnabled = false }
        setupLog.text = ""
        val log: (String) -> Unit = { line -> runOnUiThread { setupLog.append(line + "\n") } }
        Thread({
            try {
                task(log)
            } catch (e: Exception) {
                log("✗ ${e.message ?: e.javaClass.simpleName}")
            }
            runOnUiThread {
                setupRunning = false
                setupButtons.forEach { it.isEnabled = true }
            }
        }, "fire-tv-setup").start()
    }

    // ------------------------------------------------------------------ backup & restore

    private fun startBackup() {
        if (!TvConnection.isConnected) return notConnectedToast()
        Toast.makeText(this, "Reading Glass Dock's settings from the TV…", Toast.LENGTH_SHORT).show()
        Thread({
            val result = GlassDockBackup.fetchBlocking()
            runOnUiThread {
                result.onSuccess { json ->
                    pendingBackupJson = json
                    runCatching { java.io.File(filesDir, "last-glassdock-backup.json").writeText(json) }
                    val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, "glassdock-backup-$date.json")
                    runCatching { startActivityForResult(intent, REQUEST_SAVE_BACKUP) }.onFailure {
                        Toast.makeText(this, "Backup kept inside Glass Remote (no file picker on this phone)", Toast.LENGTH_LONG).show()
                    }
                }.onFailure {
                    AlertDialog.Builder(this).setTitle("Backup didn't work").setMessage(it.message).setPositiveButton("OK", null).show()
                }
            }
        }, "glassdock-backup").start()
    }

    private fun pickBackupToRestore() {
        if (!TvConnection.isConnected) return notConnectedToast()
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        runCatching { startActivityForResult(intent, REQUEST_OPEN_BACKUP) }
    }

    @Deprecated("Activity results without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        when (requestCode) {
            REQUEST_SAVE_BACKUP -> {
                val json = pendingBackupJson
                pendingBackupJson = null
                if (resultCode != RESULT_OK || uri == null || json == null) {
                    Toast.makeText(this, "Not saved to a file. The latest backup is still kept inside Glass Remote.", Toast.LENGTH_LONG).show()
                    return
                }
                val ok = runCatching { contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } }.isSuccess
                Toast.makeText(this, if (ok) "Glass Dock backup saved" else "Couldn't write that file", Toast.LENGTH_SHORT).show()
            }
            REQUEST_OPEN_BACKUP -> {
                if (resultCode != RESULT_OK || uri == null) return
                val json = runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
                if (json == null || !GlassDockBackup.isBackup(json)) {
                    Toast.makeText(this, "That file isn't a Glass Dock backup", Toast.LENGTH_LONG).show()
                    return
                }
                AlertDialog.Builder(this)
                    .setTitle("Restore this backup?")
                    .setMessage("${GlassDockBackup.describe(json)}\n\nThis replaces Glass Dock's current settings on the TV, then restarts its Home screen.")
                    .setPositiveButton("Restore") { _, _ -> restoreBackup(json) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun restoreBackup(json: String) {
        Toast.makeText(this, "Sending the backup to your TV…", Toast.LENGTH_SHORT).show()
        Thread({
            val result = GlassDockBackup.restoreBlocking(applicationContext, json)
            runOnUiThread {
                result.onSuccess {
                    Toast.makeText(this, "Restored. Glass Dock is restarting on the TV.", Toast.LENGTH_LONG).show()
                }.onFailure {
                    AlertDialog.Builder(this).setTitle("Restore didn't work").setMessage(it.message).setPositiveButton("OK", null).show()
                }
            }
        }, "glassdock-restore").start()
    }

    // ------------------------------------------------------------------ connection

    private fun connectNow() {
        val host = hostInput.text.toString()
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(hostInput.windowToken, 0)
        TvConnection.connect(this, host)
    }

    private fun findTvs() {
        Toast.makeText(this, "Scanning your Wi-Fi for TVs with ADB on…", Toast.LENGTH_SHORT).show()
        Thread({
            val hosts = runCatching { TvConnection.scanForTvs(applicationContext) }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (hosts.isEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("No TVs found")
                        .setMessage("Make sure the TV is on, ADB Debugging is on (Settings › My Fire TV › Developer Options) and your phone is on the same Wi-Fi. You can also type the IP from Settings › My Fire TV › About › Network.")
                        .setPositiveButton("OK", null)
                        .show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Pick your TV")
                        .setItems(hosts.toTypedArray()) { _, which ->
                            hostInput.setText(hosts[which])
                            connectNow()
                        }
                        .show()
                }
            }
        }, "tv-scan").start()
    }

    private fun renderState(state: TvState) {
        val (color, text) = when (state) {
            TvState.Disconnected -> Color.GRAY to "Not connected"
            is TvState.Connecting -> Ui.WARN to
                "Connecting to ${state.host}… First time? Look at the TV: tick \"Always allow from this computer\" and press OK."
            is TvState.Connected -> Ui.OK to buildString {
                append("Connected to ${state.model} (${state.host})")
                if (!state.hasGlassDock) append("\nGlass Dock isn't installed yet — use the Setup tab.")
            }
            is TvState.Failed -> Ui.ERROR to state.reason
        }
        (statusDot.background as GradientDrawable).setColor(color)
        statusText.text = text
        connectButton.text = if (state is TvState.Connected) "Reconnect" else "Connect"
        if (state is TvState.Connected) {
            RemoteService.start(this)
            refreshSleepTimer()
            if (AppPrefs.touchpadMode(this)) PointerLink.probe()
        } else {
            showSleepTimer(null)
        }
    }

    private fun notConnectedToast() {
        Toast.makeText(this, "Connect to your TV first", Toast.LENGTH_SHORT).show()
    }

    private fun requestPermissionsIfNeeded() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 37) wanted += "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= 33 && AppPrefs.notificationRemote(this)) wanted += "android.permission.POST_NOTIFICATIONS"
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 33) return
        val permission = "android.permission.POST_NOTIFICATIONS"
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permission), REQUEST_PERMISSIONS)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) RemoteService.start(this)
    }

    private fun scroll(content: View): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        content.setPadding(dp(2), dp(6), dp(2), dp(24))
        addView(content)
    }

    companion object {
        private const val REQUEST_PERMISSIONS = 1
        private const val REQUEST_SAVE_BACKUP = 2
        private const val REQUEST_OPEN_BACKUP = 3

        /** True while the app is on screen (the notification remote stays while it is). */
        @Volatile
        var isVisible: Boolean = false
            private set
    }
}
