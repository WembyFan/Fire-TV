package com.glassdock.launcher

import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Platform-agnostic TV settings hub supporting Fire OS, Android TV, and Google TV,
 * plus Glass Dock in-app GitHub Releases updater and weather unit preferences.
 */
class SettingsHubActivity : Activity() {

    private data class SettingsItem(
        val key: String,
        val iconType: String,
        val title: String,
        val subtitle: String,
        val accentHex: String,
        val tileTopHex: String,
        val tileBottomHex: String,
        val componentClass: String? = null,
        val fallbackActions: List<String> = emptyList(),
        val onCustomClick: (() -> Unit)? = null
    )

    private data class WebhookSlotViews(
        val keyLabelView: TextView,
        val enabledBtn: TextView,
        val triggerBtn: TextView,
        val urlInput: EditText
    )

    private val isFireTv: Boolean by lazy { detectFireTvEnvironment() }
    private val allItems: List<SettingsItem> by lazy { buildSettingsItems() }

    private var rootScrollView: ScrollView? = null
    private var webhooksSectionView: LinearLayout? = null
    private var firstWebhookFocusView: View? = null
    private var updateSubtitleView: TextView? = null
    private var weatherSubtitleView: TextView? = null
    private var webhooksSubtitleView: TextView? = null
    private var screensaverSubtitleView: TextView? = null
    private var websitesSubtitleView: TextView? = null
    private var websitesSectionView: LinearLayout? = null
    private var websitesListContainer: LinearLayout? = null
    private var websiteNameInput: EditText? = null
    private var websiteUrlInput: EditText? = null
    private var websiteAddButton: TextView? = null
    private val webhookSlotViews = mutableMapOf<WebhookSlot, WebhookSlotViews>()

    private var updateDialog: Dialog? = null
    private var keyBindDialog: Dialog? = null
    private var screensaverDialog: Dialog? = null
    private var dialogStatusView: TextView? = null
    private var dialogNotesView: TextView? = null
    private var dialogProgressTrack: FrameLayout? = null
    private var dialogProgressFill: View? = null
    private var dialogPrimaryBtn: TextView? = null
    private var dialogAutoBtn: TextView? = null

    private val updateListener: (UpdateState) -> Unit = { state ->
        if (!isFinishing && !isDestroyed) {
            renderUpdateCardSubtitle(state)
            renderUpdateDialogState(state)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        setContentView(buildRoot())
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATER, false)) {
            window.decorView.post {
                if (!isFinishing && !isDestroyed) openUpdateDialog()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        UpdateManager.addListener(updateListener)
        HomeRedirectService.ensureVolumeMonitorStarted()
        refreshWeatherSubtitle()
        refreshScreensaverSubtitle()
        refreshWebhooksUi()
        refreshWebsitesUi()
    }

    override fun onPause() {
        UpdateManager.removeListener(updateListener)
        dismissKeyBindDialog()
        super.onPause()
    }

    override fun onDestroy() {
        dismissKeyBindDialog()
        screensaverDialog?.dismiss()
        screensaverDialog = null
        updateDialog?.dismiss()
        updateDialog = null
        super.onDestroy()
    }

    private fun buildRoot(): ScrollView = ScrollView(this).apply {
        rootScrollView = this
        background = UiTheme.backdrop()
        isFillViewport = true
        clipChildren = false
        clipToPadding = false
        addView(buildContainer())
    }

    private fun buildContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(52), dp(36), dp(52), dp(44))
        clipChildren = false
        clipToPadding = false
        addView(buildHeader())
        addView(buildAvailableGrid())
        addView(buildWebsitesSection())
        addView(buildWebhooksSection())
    }

    private fun buildHeader(): FrameLayout = FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(24) }
        addView(buildHeaderTitle())
        addView(buildHeaderHint())
    }

    private fun buildHeaderTitle(): TextView = TextView(this).apply {
        text = if (isFireTv) "Fire TV Settings" else "TV Settings"
        textSize = 26f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(Color.WHITE)
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.START or Gravity.CENTER_VERTICAL
        )
    }

    private fun buildHeaderHint(): TextView = TextView(this).apply {
        text = "v${UpdateManager.currentVersionName(this@SettingsHubActivity)}  ·  Back to return"
        textSize = 13f
        setTextColor(Color.parseColor("#6E7C8E"))
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL
        )
    }

    private fun buildAvailableGrid(): GridLayout = GridLayout(this).apply {
        columnCount = 3
        clipChildren = false
        clipToPadding = false
        populateGrid(this, allItems.filter(::isItemAvailable))
    }

    private fun populateGrid(grid: GridLayout, items: List<SettingsItem>) {
        items.forEachIndexed { idx, item ->
            val card = buildSettingsCard(item)
            grid.addView(card)
            if (idx == 0) card.requestFocus()
        }
    }

    private fun buildSettingsCard(item: SettingsItem): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = UiTheme.glassCard(context, item.accentHex, false)
        layoutParams = GridLayout.LayoutParams().apply {
            width = dp(268)
            height = dp(86)
            setMargins(dp(8), dp(8), dp(8), dp(8))
        }
        addView(buildCardIcon(item))
        addView(buildCardLabels(item))
        bindCardInteractions(this, item)
    }

    private fun buildCardIcon(item: SettingsItem): FrameLayout = FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(14) }
        background = UiTheme.iconTile(context, item.tileTopHex, item.tileBottomHex, radiusDp = 14)
        addView(UtilityIconView(context, item.iconType))
    }

    private fun buildCardLabels(item: SettingsItem): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        addView(buildLabelText(item.title, 15f, Color.WHITE, Typeface.BOLD, 0))
        val subtitle = buildLabelText(
            item.subtitle,
            12f,
            Color.parseColor("#7E8C9E"),
            Typeface.NORMAL,
            dp(2)
        )
        when (item.key) {
            KEY_UPDATE_CARD -> updateSubtitleView = subtitle
            KEY_WEATHER_CARD -> weatherSubtitleView = subtitle
            KEY_WEBHOOKS_CARD -> webhooksSubtitleView = subtitle
            KEY_SCREENSAVER_CARD -> screensaverSubtitleView = subtitle
            KEY_WEBSITES_CARD -> websitesSubtitleView = subtitle
        }
        addView(subtitle)
    }

    private fun buildLabelText(
        content: String,
        sizeSp: Float,
        color: Int,
        style: Int,
        topPaddingPx: Int
    ): TextView = TextView(this).apply {
        text = content
        textSize = sizeSp
        typeface = Typeface.create("sans-serif-medium", style)
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, topPaddingPx, 0, 0)
    }

    private fun bindCardInteractions(card: LinearLayout, item: SettingsItem) {
        card.setOnFocusChangeListener { view, focused ->
            view.animateFocus(focused, 1.04f)
            view.background = UiTheme.glassCard(this, item.accentHex, focused)
        }
        card.setOnClickListener { openSubSetting(item) }
    }

    private fun openSubSetting(item: SettingsItem) {
        val customAction = item.onCustomClick
        if (customAction != null) {
            customAction()
            return
        }
        launchSystemSetting(item)
    }

    private fun toggleWeatherUnit() {
        val nextFahrenheit = !WeatherClient.isFahrenheit(this)
        WeatherClient.setFahrenheit(this, nextFahrenheit)
        refreshWeatherSubtitle()
        val label = if (nextFahrenheit) "Fahrenheit (°F)" else "Celsius (°C)"
        Toast.makeText(this, "Weather units set to $label", Toast.LENGTH_SHORT).show()
    }

    private fun weatherSubtitleText(): String {
        val unit = if (WeatherClient.isFahrenheit(this)) "°F (Fahrenheit)" else "°C (Celsius)"
        val city = WeatherClient.cachedCity(this)
        return if (city != null) "$city · $unit" else "Auto location · $unit"
    }

    private fun refreshWeatherSubtitle() {
        weatherSubtitleView?.text = weatherSubtitleText()
    }

    private fun screensaverSubtitleText(): String {
        val timeoutMs = ScreensaverPrefs.getTimeoutMs(this)
        val label = ScreensaverPrefs.formatTimeoutLabel(timeoutMs)
        return if (timeoutMs <= 0L) "Off · Manual launch only" else "Idle timeout: $label"
    }

    private fun refreshScreensaverSubtitle() {
        screensaverSubtitleView?.text = screensaverSubtitleText()
    }

    private fun openScreensaverDialog() {
        screensaverDialog?.dismiss()

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F00C1322"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(500), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        card.addView(TextView(this).apply {
            text = "Screensaver"
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        card.addView(TextView(this).apply {
            text = "Activates automatically after the idle timeout when no video or audio is streaming."
            textSize = 13.5f
            setTextColor(Color.parseColor("#9FB0C4"))
            setPadding(0, dp(8), 0, dp(16))
        })

        val optionGrid = GridLayout(this).apply {
            columnCount = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(20) }
        }

        val optionViews = mutableListOf<Pair<ScreensaverPrefs.TimeoutOption, TextView>>()

        fun styleTimeoutOption(option: ScreensaverPrefs.TimeoutOption, view: TextView, focused: Boolean) {
            val selected = ScreensaverPrefs.getTimeoutMs(this) == option.timeoutMs
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(
                    Color.parseColor(
                        when {
                            focused -> "#2A364F"
                            selected -> "#3338BDF8"
                            else -> "#660D121D"
                        }
                    )
                )
                val strokeColor = when {
                    focused -> Color.WHITE
                    selected -> Color.parseColor("#38BDF8")
                    else -> Color.parseColor("#24FFFFFF")
                }
                setStroke(dp(if (focused || selected) 2 else 1), strokeColor)
            }
            view.setTextColor(
                when {
                    focused -> Color.WHITE
                    selected -> Color.parseColor("#38BDF8")
                    else -> Color.parseColor("#CBD5E1")
                }
            )
        }

        fun refreshAllOptionStyles() {
            optionViews.forEach { (opt, v) -> styleTimeoutOption(opt, v, v.hasFocus()) }
        }

        var selectedFocusView: View? = null
        val currentTimeout = ScreensaverPrefs.getTimeoutMs(this)

        ScreensaverPrefs.TIMEOUT_OPTIONS.forEach { option ->
            val btn = TextView(this).apply {
                text = option.label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                isFocusable = true
                isFocusableInTouchMode = true
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = dp(100)
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                setOnFocusChangeListener { _, focused ->
                    animateFocus(focused, 1.05f)
                    styleTimeoutOption(option, this, focused)
                }
                setOnClickListener {
                    ScreensaverPrefs.setTimeoutMs(this@SettingsHubActivity, option.timeoutMs)
                    HomeRedirectService.refreshIdleScreensaverTimer()
                    refreshScreensaverSubtitle()
                    refreshAllOptionStyles()
                    val msg = if (option.timeoutMs <= 0L) {
                        "Screensaver auto-start turned off"
                    } else {
                        "Screensaver timeout set to ${option.label}"
                    }
                    Toast.makeText(this@SettingsHubActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            optionViews.add(option to btn)
            styleTimeoutOption(option, btn, focused = false)
            if (option.timeoutMs == currentTimeout) {
                selectedFocusView = btn
            }
            optionGrid.addView(btn)
        }
        card.addView(optionGrid)

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }

        val startNowBtn = buildDialogButton("Start Now") {
            dialog.dismiss()
            startActivity(Intent(this, ScreensaverActivity::class.java))
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10)
        }

        val closeBtn = buildDialogButton("Close") {
            dialog.dismiss()
        }

        buttonRow.addView(startNowBtn)
        buttonRow.addView(closeBtn)
        card.addView(buttonRow)

        dialog.setContentView(card)
        dialog.setOnDismissListener {
            screensaverDialog = null
        }

        screensaverDialog = dialog
        dialog.show()
        dialog.window?.setLayout(dp(500), LinearLayout.LayoutParams.WRAP_CONTENT)
        (selectedFocusView ?: startNowBtn).requestFocus()
    }

    // ---------------------------------------------------------------------------------------
    // Pinned websites
    // ---------------------------------------------------------------------------------------

    private fun websitesSubtitleText(): String {
        val count = WebShortcutStore.load(this).size
        return when (count) {
            0 -> "Add website tiles to Home"
            1 -> "1 website"
            else -> "$count websites"
        }
    }

    private fun refreshWebsitesUi() {
        websitesSubtitleView?.text = websitesSubtitleText()
        rebuildWebsiteRows()
    }

    private fun focusWebsitesSection() {
        val section = websitesSectionView ?: return
        rootScrollView?.post {
            rootScrollView?.smoothScrollTo(0, section.top)
            (websiteUrlInput ?: websiteAddButton)?.requestFocus()
        }
    }

    private fun buildWebsitesSection(): LinearLayout = LinearLayout(this).apply {
        websitesSectionView = this
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(28) }

        addView(TextView(this@SettingsHubActivity).apply {
            text = "Pinned Websites"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        addView(TextView(this@SettingsHubActivity).apply {
            text = "Add a website to get a Home screen tile for it. Sites open full-screen: arrows move the pointer, Select clicks, Menu switches to D-pad navigation, Back goes back."
            textSize = 12.5f
            setTextColor(Color.parseColor("#7E8C9E"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(14)
            }
        })

        addView(buildAddWebsiteCard())

        val list = LinearLayout(this@SettingsHubActivity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        websitesListContainer = list
        addView(list)
        rebuildWebsiteRows()
    }

    private fun buildAddWebsiteCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = UiTheme.glassCard(context, WEBSITES_ACCENT, false, radiusDp = 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val addBtn = buildSlotActionButton("+ Add to Home") { submitNewWebsite() }
        websiteAddButton = addBtn

        val nameInput = buildWebsiteField(
            hintText = "Name (optional)",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            weight = 1f
        ) { addBtn.requestFocus() }
        val urlInput = buildWebsiteField(
            hintText = "Web address, e.g. bbc.co.uk/news",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            weight = 2f
        ) { nameInput.requestFocus() }
        websiteNameInput = nameInput
        websiteUrlInput = urlInput

        card.addView(urlInput)
        card.addView(nameInput)
        card.addView(addBtn)
        return card
    }

    private fun buildWebsiteField(
        hintText: String,
        inputTypeFlags: Int,
        weight: Float,
        onDone: () -> Unit
    ): EditText = EditText(this).apply {
        hint = hintText
        textSize = 13f
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#546375"))
        isSingleLine = true
        inputType = inputTypeFlags
        imeOptions = EditorInfo.IME_ACTION_DONE
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = buildUrlFieldBackground(WEBSITES_ACCENT, focused = false)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
            .apply { marginEnd = dp(10) }
        setOnFocusChangeListener { v, focused ->
            v.background = buildUrlFieldBackground(WEBSITES_ACCENT, focused)
        }
        setOnEditorActionListener { v, actionId, event ->
            val isSubmit = actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_NEXT ||
                actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.action == KeyEvent.ACTION_DOWN &&
                    (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER))
            if (isSubmit) {
                hideSoftKeyboard(v)
                onDone()
            }
            isSubmit
        }
    }

    private fun submitNewWebsite() {
        val urlInput = websiteUrlInput ?: return
        val nameInput = websiteNameInput ?: return
        if (WebShortcutStore.load(this).size >= WebShortcutStore.MAX_SHORTCUTS) {
            Toast.makeText(
                this,
                "Max ${WebShortcutStore.MAX_SHORTCUTS} websites — remove one first",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val shortcut = WebShortcutStore.add(
            this,
            nameInput.text?.toString().orEmpty(),
            urlInput.text?.toString().orEmpty()
        )
        if (shortcut == null) {
            Toast.makeText(this, "Enter a valid web address, e.g. example.com", Toast.LENGTH_SHORT).show()
            urlInput.requestFocus()
            return
        }

        val message = when (FavoritesStore.toggleFavorite(this, WebShortcutStore.toAppSpec(shortcut))) {
            FavoriteToggleResult.LIMIT_REACHED ->
                "Added ${shortcut.title}, but Home is full (${FavoritesStore.MAX_FAVORITES} tiles). Unpin something, then use Pin to Home."
            else -> "Added ${shortcut.title} to Home"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        urlInput.setText("")
        nameInput.setText("")
        refreshWebsitesUi()
        websiteAddButton?.requestFocus()
    }

    private fun rebuildWebsiteRows() {
        val list = websitesListContainer ?: return
        list.removeAllViews()
        val shortcuts = WebShortcutStore.load(this)
        if (shortcuts.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "No websites yet."
                textSize = 13f
                setTextColor(Color.parseColor("#64748B"))
                setPadding(dp(6), dp(2), 0, dp(6))
            })
            return
        }
        shortcuts.forEach { list.addView(buildWebsiteRow(it)) }
    }

    private fun buildWebsiteRow(shortcut: WebShortcut): LinearLayout {
        val app = WebShortcutStore.toAppSpec(shortcut)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = UiTheme.glassCard(context, app.accentHex, false, radiusDp = 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        row.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(14) }
            background = UiTheme.iconTile(context, app.tileTopHex, app.tileBottomHex, radiusDp = 12)
            clipToOutline = true
            addView(AppCatalog.createIconView(context, app, paddingDp = 4))
        })

        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(buildLabelText(shortcut.title, 15f, Color.WHITE, Typeface.BOLD, 0))
            addView(buildLabelText(shortcut.url, 12f, Color.parseColor("#7E8C9E"), Typeface.NORMAL, dp(2)))
        })

        val openBtn = buildSlotActionButton("Open") {
            AppCatalog.launch(this, app)
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) }

        lateinit var pinBtn: TextView
        fun renderPin() {
            val pinned = FavoritesStore.isFavorite(this, app)
            pinBtn.text = if (pinned) "★ On Home" else "Pin to Home"
            val color = Color.parseColor(if (pinned) "#38BDF8" else "#CBD5E1")
            pinBtn.tag = color
            if (!pinBtn.hasFocus()) pinBtn.setTextColor(color)
        }
        pinBtn = buildSlotActionButton("") {
            val message = when (FavoritesStore.toggleFavorite(this, app)) {
                FavoriteToggleResult.PINNED -> "Pinned ${shortcut.title} to Home"
                FavoriteToggleResult.UNPINNED -> "Removed ${shortcut.title} from Home"
                FavoriteToggleResult.LIMIT_REACHED ->
                    "Max ${FavoritesStore.MAX_FAVORITES} pinned tiles — unpin one first"
            }
            renderPin()
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) }
        renderPin()

        val removeBtn = buildSlotActionButton("Remove") {
            if (FavoritesStore.isFavorite(this, app)) FavoritesStore.toggleFavorite(this, app)
            WebShortcutStore.remove(this, shortcut.id)
            Toast.makeText(this, "Removed ${shortcut.title}", Toast.LENGTH_SHORT).show()
            refreshWebsitesUi()
            websiteAddButton?.requestFocus()
        }

        row.addView(openBtn)
        row.addView(pinBtn)
        row.addView(removeBtn)
        return row
    }

    private fun webhooksSubtitleText(): String {
        val active = WebhookMappingStore.activeCount(this)
        return if (active > 0) {
            "Home Assistant · $active active"
        } else {
            "Home Assistant · Remote keys"
        }
    }

    private fun refreshWebhooksUi() {
        webhooksSubtitleView?.text = webhooksSubtitleText()
        WebhookSlot.entries.forEach(::refreshWebhookSlotRow)
    }

    private fun focusWebhooksSection() {
        val section = webhooksSectionView ?: return
        rootScrollView?.post {
            rootScrollView?.smoothScrollTo(0, section.top)
            firstWebhookFocusView?.requestFocus()
        }
    }

    private fun buildWebhooksSection(): LinearLayout = LinearLayout(this).apply {
        webhooksSectionView = this
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(28) }

        addView(TextView(this@SettingsHubActivity).apply {
            text = "Home Assistant · Remote Webhooks"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        addView(TextView(this@SettingsHubActivity).apply {
            text = "Bind any remote button (e.g. Channel +/-, Rewind/FF, or Long Press on D-pad) to send local HTTP POST webhooks."
            textSize = 12.5f
            setTextColor(Color.parseColor("#7E8C9E"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(14)
            }
        })

        WebhookSlot.entries.forEachIndexed { index, slot ->
            addView(buildWebhookSlotCard(slot, isFirst = index == 0))
        }
    }

    private fun buildWebhookSlotCard(slot: WebhookSlot, isFirst: Boolean): LinearLayout {
        val mapping = WebhookMappingStore.loadSlot(this, slot)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = UiTheme.glassCard(context, slot.accentHex, false, radiusDp = 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(slot.accentHex))
            }
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(10)
            }
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleCol.addView(TextView(this).apply {
            text = slot.title
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        val keyLabelView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(keyLabelView)

        val enabledBtn = buildSlotActionButton("") {
            val current = WebhookMappingStore.loadSlot(this, slot)
            WebhookMappingStore.saveMapping(this, current.copy(enabled = !current.enabled))
            refreshWebhooksUi()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        }

        val triggerBtn = buildSlotActionButton("") {
            val current = WebhookMappingStore.loadSlot(this, slot)
            val nextMode = if (current.triggerMode == TriggerMode.SINGLE_PRESS) {
                TriggerMode.LONG_PRESS
            } else {
                TriggerMode.SINGLE_PRESS
            }
            WebhookMappingStore.saveMapping(this, current.copy(triggerMode = nextMode))
            refreshWebhooksUi()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        }

        val bindBtn = buildSlotActionButton("Bind Key") {
            openKeyBindDialog(slot)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        }
        if (isFirst) firstWebhookFocusView = bindBtn

        val clearBtn = buildSlotActionButton("Clear") {
            val current = WebhookMappingStore.loadSlot(this, slot)
            WebhookMappingStore.saveMapping(this, current.copy(keyCode = KeyEvent.KEYCODE_UNKNOWN))
            refreshWebhooksUi()
            Toast.makeText(this, "${slot.title} key cleared", Toast.LENGTH_SHORT).show()
        }

        topRow.addView(dot)
        topRow.addView(titleCol)
        topRow.addView(enabledBtn)
        topRow.addView(triggerBtn)
        topRow.addView(bindBtn)
        topRow.addView(clearBtn)
        card.addView(topRow)

        val urlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        lateinit var testBtn: TextView

        val urlInput = EditText(this).apply {
            setText(mapping.webhookUrl)
            hint = slot.urlHint
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#546375"))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            setImeActionLabel("Done", EditorInfo.IME_ACTION_DONE)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = buildUrlFieldBackground(slot.accentHex, focused = false)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginEnd = dp(10) }

            setOnFocusChangeListener { v, focused ->
                v.background = buildUrlFieldBackground(slot.accentHex, focused)
                if (!focused) {
                    persistSlotUrl(slot, text?.toString().orEmpty())
                }
            }
            setOnEditorActionListener { v, actionId, event ->
                val isSubmitAction = actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_NEXT ||
                    actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEND ||
                    (event != null && event.action == KeyEvent.ACTION_DOWN &&
                        (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER))
                if (isSubmitAction) {
                    persistSlotUrl(slot, text?.toString().orEmpty())
                    hideSoftKeyboard(v)
                    testBtn.requestFocus()
                    true
                } else {
                    false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    persistSlotUrl(slot, s?.toString().orEmpty())
                }
            })
        }

        testBtn = buildSlotActionButton("Test") {
            val url = urlInput.text?.toString().orEmpty().trim()
            persistSlotUrl(slot, url)
            if (url.isEmpty()) {
                Toast.makeText(this, "Enter a webhook URL first", Toast.LENGTH_SHORT).show()
                return@buildSlotActionButton
            }
            Toast.makeText(this, "Sending test POST for ${slot.title}...", Toast.LENGTH_SHORT).show()
            WebhookDispatcher.dispatchAsync(url) { result ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, "${slot.title}: ${result.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        urlRow.addView(urlInput)
        urlRow.addView(testBtn)
        card.addView(urlRow)

        webhookSlotViews[slot] = WebhookSlotViews(
            keyLabelView = keyLabelView,
            enabledBtn = enabledBtn,
            triggerBtn = triggerBtn,
            urlInput = urlInput
        )
        refreshWebhookSlotRow(slot)
        return card
    }

    private fun buildSlotActionButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = UiTheme.pillButton(context, false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnFocusChangeListener { v, focused ->
                v.background = UiTheme.pillButton(context, focused)
                v.animateFocus(focused, 1.05f)
                setTextColor(if (focused) Color.WHITE else (v.tag as? Int ?: Color.parseColor("#CBD5E1")))
            }
            setOnClickListener { onClick() }
        }

    private fun buildUrlFieldBackground(accentHex: String, focused: Boolean): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(Color.parseColor(if (focused) "#8C0A1220" else "#59060B14"))
            val strokeColor = if (focused) Color.parseColor(accentHex) else Color.parseColor("#24FFFFFF")
            setStroke(dp(if (focused) 2 else 1), strokeColor)
        }

    private fun persistSlotUrl(slot: WebhookSlot, rawUrl: String) {
        val current = WebhookMappingStore.loadSlot(this, slot)
        val cleaned = rawUrl.trim()
        if (current.webhookUrl != cleaned) {
            WebhookMappingStore.saveMapping(this, current.copy(webhookUrl = cleaned))
            webhooksSubtitleView?.text = webhooksSubtitleText()
        }
    }

    private fun refreshWebhookSlotRow(slot: WebhookSlot) {
        val views = webhookSlotViews[slot] ?: return
        val mapping = WebhookMappingStore.loadSlot(this, slot)

        val keyName = WebhookMappingStore.formatKeyName(mapping.keyCode)
        val isBound = mapping.keyCode != KeyEvent.KEYCODE_UNKNOWN
        views.keyLabelView.text = if (isBound) "Bound key: $keyName" else "Bound key: Not bound"
        views.keyLabelView.setTextColor(
            Color.parseColor(if (isBound) "#93C5FD" else "#64748B")
        )

        views.enabledBtn.text = if (mapping.enabled) "Enabled" else "Disabled"
        val enabledColor = Color.parseColor(if (mapping.enabled) "#34D399" else "#94A3B8")
        views.enabledBtn.tag = enabledColor
        if (!views.enabledBtn.hasFocus()) {
            views.enabledBtn.setTextColor(enabledColor)
        }

        views.triggerBtn.text = mapping.triggerMode.label
        val triggerColor = Color.parseColor(
            if (mapping.triggerMode == TriggerMode.LONG_PRESS) "#FBBF24" else "#CBD5E1"
        )
        views.triggerBtn.tag = triggerColor
        if (!views.triggerBtn.hasFocus()) {
            views.triggerBtn.setTextColor(triggerColor)
        }

        if (!views.urlInput.hasFocus() && views.urlInput.text?.toString() != mapping.webhookUrl) {
            views.urlInput.setText(mapping.webhookUrl)
        }
    }

    private fun hideSoftKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun openKeyBindDialog(slot: WebhookSlot) {
        dismissKeyBindDialog()
        val current = WebhookMappingStore.loadSlot(this, slot)
        val openedAtUptimeMs = SystemClock.uptimeMillis()
        val capturedOnce = AtomicBoolean(false)

        var dialogRef: Dialog? = null
        fun completeCapture(code: Int) {
            if (!capturedOnce.compareAndSet(false, true)) return
            HomeRedirectService.stopKeyCapture()
            if (isFinishing || isDestroyed) return
            val latest = WebhookMappingStore.loadSlot(this@SettingsHubActivity, slot)
            WebhookMappingStore.saveMapping(
                this@SettingsHubActivity,
                latest.copy(keyCode = code)
            )
            refreshWebhooksUi()
            Toast.makeText(
                this@SettingsHubActivity,
                "${slot.title} bound to ${KeyEvent.keyCodeToString(code)}",
                Toast.LENGTH_SHORT
            ).show()
            dialogRef?.dismiss()
        }

        val dialog = object : Dialog(this@SettingsHubActivity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.downTime < openedAtUptimeMs || event.repeatCount > 0) {
                        return true
                    }
                    val code = event.keyCode
                    if (code == KeyEvent.KEYCODE_BACK) {
                        dismiss()
                        return true
                    }
                    if (code == KeyEvent.KEYCODE_HOME ||
                        code == KeyEvent.KEYCODE_POWER ||
                        code == KeyEvent.KEYCODE_UNKNOWN
                    ) {
                        return false
                    }
                    completeCapture(code)
                    return true
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dialogRef = dialog

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F00C1322"))
                setStroke(dp(1), Color.parseColor(slot.accentHex))
            }
            layoutParams = LinearLayout.LayoutParams(dp(480), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        card.addView(TextView(this).apply {
            text = "Bind Key · ${slot.title}"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        card.addView(TextView(this).apply {
            text = "Current: ${WebhookMappingStore.formatKeyName(current.keyCode)}"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, dp(8), 0, dp(12))
        })

        card.addView(TextView(this).apply {
            val hasVolumeMonitor = FireOsVolumeKeyMonitor.hasReadLogsPermission(this@SettingsHubActivity)
            text = if (hasVolumeMonitor) {
                "Press any button on your remote now (including Volume +/- and Mute) to bind it to ${slot.title}."
            } else {
                "Press any button on your remote now to bind it to ${slot.title}.\n\nTip: Grant READ_LOGS via install.sh / ADB to also capture Fire TV Volume +/- keys over HDMI."
            }
            textSize = 13.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(3).toFloat(), 1f)
        })

        card.addView(TextView(this).apply {
            text = "Press Back to cancel"
            textSize = 12f
            setTextColor(Color.parseColor("#6E7C8E"))
            setPadding(0, dp(18), 0, 0)
        })

        dialog.setContentView(card)
        dialog.setOnDismissListener {
            HomeRedirectService.stopKeyCapture()
            keyBindDialog = null
        }

        HomeRedirectService.startKeyCapture(::completeCapture)
        keyBindDialog = dialog
        dialog.show()
        dialog.window?.setLayout(dp(500), LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun dismissKeyBindDialog() {
        HomeRedirectService.stopKeyCapture()
        keyBindDialog?.dismiss()
        keyBindDialog = null
    }

    private fun renderUpdateCardSubtitle(state: UpdateState) {
        val view = updateSubtitleView ?: return
        val current = UpdateManager.currentVersionName(this)
        view.text = when (state) {
            is UpdateState.Idle -> "v$current · Check GitHub Releases"
            is UpdateState.Checking -> "Checking GitHub Releases..."
            is UpdateState.UpToDate -> "v${state.currentVersion} · Up to date"
            is UpdateState.Available -> "v${state.release.versionName} available"
            is UpdateState.Downloading -> "Downloading v${state.release.versionName} (${state.progressPercent}%)"
            is UpdateState.ReadyToInstall -> "Ready to install v${state.release.versionName}"
            is UpdateState.Error -> state.message
        }
    }

    private fun openUpdateDialog() {
        updateDialog?.dismiss()

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F00C1322"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(500), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        card.addView(TextView(this).apply {
            text = "Glass Dock Updates"
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        val statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#9FB0C4"))
            setPadding(0, dp(8), 0, dp(12))
        }
        dialogStatusView = statusView
        card.addView(statusView)

        val progressFill = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#38BDF8"))
            }
            layoutParams = FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        dialogProgressFill = progressFill

        val progressTrack = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#24FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8)
            ).apply { bottomMargin = dp(12) }
            addView(progressFill)
        }
        dialogProgressTrack = progressTrack
        card.addView(progressTrack)

        val notesView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        dialogNotesView = notesView

        val notesScroller = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(130)
            ).apply { bottomMargin = dp(18) }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#59060B14"))
                setStroke(dp(1), Color.parseColor("#1AFFFFFF"))
            }
            addView(notesView)
        }
        card.addView(notesScroller)

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }

        val autoBtn = buildDialogButton(autoDownloadLabel()) {
            val next = !UpdateManager.isAutoDownloadEnabled(this)
            UpdateManager.setAutoDownloadEnabled(this, next)
            dialogAutoBtn?.text = autoDownloadLabel()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10)
        }
        dialogAutoBtn = autoBtn

        val primaryBtn = buildDialogButton("Check Now") {
            handleUpdatePrimaryAction()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10)
        }
        dialogPrimaryBtn = primaryBtn

        val closeBtn = buildDialogButton("Close") {
            dialog.dismiss()
        }

        buttonRow.addView(autoBtn)
        buttonRow.addView(primaryBtn)
        buttonRow.addView(closeBtn)
        card.addView(buttonRow)

        dialog.setContentView(card)
        dialog.setOnDismissListener {
            updateDialog = null
            dialogStatusView = null
            dialogNotesView = null
            dialogProgressTrack = null
            dialogProgressFill = null
            dialogPrimaryBtn = null
            dialogAutoBtn = null
        }

        updateDialog = dialog
        dialog.show()
        dialog.window?.setLayout(dp(520), LinearLayout.LayoutParams.WRAP_CONTENT)
        renderUpdateDialogState(UpdateManager.currentState)
        primaryBtn.requestFocus()

        if (UpdateManager.currentState is UpdateState.Idle) {
            UpdateManager.checkForUpdates(this, force = true)
        }
    }

    private fun buildDialogButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = UiTheme.pillButton(context, false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnFocusChangeListener { v, focused ->
                v.background = UiTheme.pillButton(context, focused)
                setTextColor(if (focused) Color.WHITE else Color.parseColor("#CBD5E1"))
            }
            setOnClickListener { onClick() }
        }

    private fun autoDownloadLabel(): String {
        return if (UpdateManager.isAutoDownloadEnabled(this)) {
            "Auto-download: ON"
        } else {
            "Auto-download: OFF"
        }
    }

    private fun handleUpdatePrimaryAction() {
        when (val state = UpdateManager.currentState) {
            is UpdateState.ReadyToInstall -> UpdateManager.installUpdate(this, state.apkFile)
            is UpdateState.Available -> UpdateManager.downloadUpdate(this, state.release)
            is UpdateState.Error -> {
                if (state.release != null) {
                    UpdateManager.downloadUpdate(this, state.release)
                } else {
                    UpdateManager.checkForUpdates(this, force = true)
                }
            }

            is UpdateState.Idle,
            is UpdateState.UpToDate -> UpdateManager.checkForUpdates(this, force = true)

            is UpdateState.Checking,
            is UpdateState.Downloading -> Unit
        }
    }

    private fun renderUpdateDialogState(state: UpdateState) {
        if (updateDialog?.isShowing != true) return

        val installed = UpdateManager.currentVersionName(this)
        val statusView = dialogStatusView ?: return
        val notesView = dialogNotesView ?: return
        val track = dialogProgressTrack ?: return
        val fill = dialogProgressFill ?: return
        val primary = dialogPrimaryBtn ?: return

        when (state) {
            is UpdateState.Idle -> {
                statusView.text = "Installed: v$installed · Ready to check GitHub Releases."
                notesView.text = "Updates are fetched directly from github.com/${BuildConfig.GITHUB_REPO}/releases."
                track.visibility = View.GONE
                primary.text = "Check Now"
                primary.isEnabled = true
            }

            is UpdateState.Checking -> {
                statusView.text = "Installed: v$installed · Checking for updates..."
                notesView.text = "Contacting GitHub Releases API..."
                track.visibility = View.GONE
                primary.text = "Checking..."
                primary.isEnabled = false
            }

            is UpdateState.UpToDate -> {
                statusView.text = "You're up to date on Glass Dock v${state.currentVersion}."
                notesView.text = "No newer release was found on GitHub."
                track.visibility = View.GONE
                primary.text = "Check Again"
                primary.isEnabled = true
            }

            is UpdateState.Available -> {
                val sizeMb = formatMegabytes(state.release.apkSizeBytes)
                statusView.text = "Update available: v${state.release.versionName} (installed v$installed · $sizeMb)"
                notesView.text = state.release.releaseNotes.ifBlank { "New Glass Dock release available." }
                track.visibility = View.GONE
                primary.text = "Download v${state.release.versionName}"
                primary.isEnabled = true
            }

            is UpdateState.Downloading -> {
                statusView.text = "Downloading v${state.release.versionName}... ${state.progressPercent}%"
                notesView.text = state.release.releaseNotes.ifBlank { "Downloading APK from GitHub Releases..." }
                track.visibility = View.VISIBLE
                track.post {
                    val widthPx = (track.width * (state.progressPercent / 100f)).toInt()
                    fill.layoutParams = FrameLayout.LayoutParams(
                        widthPx.coerceAtLeast(dp(6)),
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                primary.text = "Downloading ${state.progressPercent}%"
                primary.isEnabled = false
            }

            is UpdateState.ReadyToInstall -> {
                statusView.text = "v${state.release.versionName} is verified and ready to install (installed v$installed)."
                notesView.text = state.release.releaseNotes.ifBlank { "Press Install to open the system updater." }
                track.visibility = View.GONE
                primary.text = "Install v${state.release.versionName}"
                primary.isEnabled = true
            }

            is UpdateState.Error -> {
                statusView.text = "Update error: ${state.message}"
                notesView.text = state.release?.releaseNotes?.ifBlank { null }
                    ?: "Check your network connection or try again."
                track.visibility = View.GONE
                primary.text = if (state.release != null) "Retry Download" else "Retry Check"
                primary.isEnabled = true
            }
        }
    }

    private fun formatMegabytes(bytes: Long): String {
        if (bytes <= 0L) return "APK"
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }

    private fun launchSystemSetting(item: SettingsItem) {
        val intent = resolveLaunchIntent(item)
        if (intent != null && startSettingsIntent(intent)) return
        Toast.makeText(this, "${item.title} could not be opened", Toast.LENGTH_SHORT).show()
    }

    private fun startSettingsIntent(intent: Intent): Boolean {
        HomeRedirectService.pauseRedirectTemporarily()
        return runCatching { startActivity(intent) }.isSuccess
    }

    private fun isItemAvailable(item: SettingsItem): Boolean {
        return item.onCustomClick != null || resolveLaunchIntent(item) != null
    }

    private fun resolveLaunchIntent(item: SettingsItem): Intent? {
        return resolveDirectIntent(item.componentClass)
            ?: resolveFallbackIntent(item.fallbackActions)
    }

    private fun resolveDirectIntent(componentClass: String?): Intent? {
        if (componentClass.isNullOrBlank()) return null
        val intent = Intent().setComponent(ComponentName(FIRE_TV_SETTINGS_PACKAGE, componentClass))
        return intent.takeIf(::canLaunch)
    }

    private fun resolveFallbackIntent(actions: List<String>): Intent? {
        return actions.asSequence()
            .map(::Intent)
            .firstOrNull(::canLaunch)
    }

    private fun canLaunch(intent: Intent): Boolean {
        val info = packageManager.resolveActivity(intent, 0)?.activityInfo ?: return false
        if (!info.exported || info.packageName in BLOCKED_SETTINGS_HOSTS) return false
        val permission = info.permission ?: return true
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun detectFireTvEnvironment(): Boolean {
        val hasFireSettings = runCatching {
            packageManager.getPackageInfo(FIRE_TV_SETTINGS_PACKAGE, 0)
        }.isSuccess
        return hasFireSettings || Build.MANUFACTURER.equals("Amazon", ignoreCase = true)
    }

    private fun buildSettingsItems(): List<SettingsItem> = listOf(
        SettingsItem(
            "wifi",
            "wifi",
            "Network & Wi-Fi",
            "Wi-Fi, proxy & signal",
            "#38BDF8",
            "#0284C7",
            "#075985",
            "com.amazon.tv.settings.v2.tv.network.NetworkActivity",
            listOf(
                Settings.ACTION_WIFI_SETTINGS,
                Settings.ACTION_WIRELESS_SETTINGS,
                Settings.ACTION_NETWORK_OPERATOR_SETTINGS
            )
        ),
        SettingsItem(
            "display",
            "display",
            "Display & Sounds",
            "Resolution, HDR & audio",
            "#A78BFA",
            "#7C3AED",
            "#4C1D95",
            "com.amazon.tv.settings.v2.tv.display_sounds.DisplayAndSoundsActivity",
            listOf(
                Settings.ACTION_DISPLAY_SETTINGS,
                Settings.ACTION_SOUND_SETTINGS
            )
        ),
        SettingsItem(
            "apps",
            "apps",
            "Applications",
            "Manage apps & permissions",
            "#34D399",
            "#059669",
            "#065F46",
            "com.amazon.tv.settings.v2.tv.applications.ApplicationsActivity",
            listOf(
                Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS,
                Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS,
                Settings.ACTION_APPLICATION_SETTINGS
            )
        ),
        SettingsItem(
            "bluetooth",
            "bluetooth",
            "Remotes & Bluetooth",
            "Controllers & speakers",
            "#60A5FA",
            "#2563EB",
            "#1E3A8A",
            "com.amazon.tv.settings.v2.tv.controllers_bluetooth_devices.ControllersAndBluetoothActivity",
            listOf(
                Settings.ACTION_BLUETOOTH_SETTINGS,
                Settings.ACTION_INPUT_METHOD_SETTINGS
            )
        ),
        SettingsItem(
            "device",
            "device",
            if (isFireTv) "My Fire TV" else "Device & System",
            "About, ADB & restart",
            "#FB923C",
            "#EA580C",
            "#9A3412",
            "com.amazon.tv.settings.v2.tv.device.DeviceActivity",
            if (isFireTv) {
                listOf(Settings.ACTION_DEVICE_INFO_SETTINGS)
            } else {
                listOf(Settings.ACTION_DEVICE_INFO_SETTINGS, Settings.ACTION_SETTINGS)
            }
        ),
        SettingsItem(
            "preferences",
            "settings",
            if (isFireTv) "Preferences" else "System Settings",
            "Privacy, language & time",
            "#94A3B8",
            "#475569",
            "#1E293B",
            "com.amazon.tv.settings.v2.tv.preferences.PreferencesActivity",
            if (isFireTv) emptyList() else listOf(Settings.ACTION_SETTINGS)
        ),
        SettingsItem(
            "accessibility",
            "settings",
            "Accessibility",
            "Services & captions",
            "#F472B6",
            "#DB2777",
            "#831843",
            "com.amazon.tv.settings.v2.tv.accessibility.AccessibilityActivity",
            listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        ),
        SettingsItem(
            "account",
            "device",
            "Account & Profile",
            if (isFireTv) "Amazon account settings" else "Accounts & sign-in",
            "#FBBF24",
            "#D97706",
            "#78350F",
            "com.amazon.tv.settings.v2.tv.my_account.MyAccountActivity",
            listOf(
                Settings.ACTION_SYNC_SETTINGS,
                Settings.ACTION_ADD_ACCOUNT
            )
        ),
        SettingsItem(
            KEY_SCREENSAVER_CARD,
            "display",
            "Screensaver",
            screensaverSubtitleText(),
            "#38BDF8",
            "#0F172A",
            "#1E293B",
            onCustomClick = ::openScreensaverDialog
        ),
        SettingsItem(
            KEY_WEATHER_CARD,
            "weather",
            "Weather Units",
            weatherSubtitleText(),
            "#FBBF24",
            "#B45309",
            "#78350F",
            onCustomClick = ::toggleWeatherUnit
        ),
        SettingsItem(
            KEY_UPDATE_CARD,
            "update",
            "Glass Dock Updates",
            if (UpdateManager.isUpdaterEnabled) {
                "v${UpdateManager.currentVersionName(this)} · Check GitHub Releases"
            } else {
                "v${UpdateManager.currentVersionName(this)} · Custom build"
            },
            "#34D399",
            "#047857",
            "#064E3B",
            onCustomClick = ::openUpdateDialog
        ),
        SettingsItem(
            KEY_WEBSITES_CARD,
            "globe",
            "Pinned Websites",
            websitesSubtitleText(),
            "#818CF8",
            "#4F46E5",
            "#312E81",
            onCustomClick = ::focusWebsitesSection
        ),
        SettingsItem(
            KEY_WEBHOOKS_CARD,
            "webhook",
            "Remote Webhooks",
            webhooksSubtitleText(),
            "#2DD4BF",
            "#0D9488",
            "#115E59",
            onCustomClick = ::focusWebhooksSection
        )
    )

    companion object {
        const val EXTRA_OPEN_UPDATER = "open_updater"
        private const val KEY_UPDATE_CARD = "glassdock_updates"
        private const val KEY_WEATHER_CARD = "glassdock_weather"
        private const val KEY_WEBHOOKS_CARD = "glassdock_webhooks"
        private const val KEY_SCREENSAVER_CARD = "glassdock_screensaver"
        private const val KEY_WEBSITES_CARD = "glassdock_websites"
        private const val WEBSITES_ACCENT = "#818CF8"
        private const val FIRE_TV_SETTINGS_PACKAGE = "com.amazon.tv.settings.v2"
        private val BLOCKED_SETTINGS_HOSTS = setOf(
            "com.amazon.tv.launcher",
            "com.amazon.firehomestarter"
        )
    }
}
