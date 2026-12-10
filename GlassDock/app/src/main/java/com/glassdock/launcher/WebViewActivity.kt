package com.glassdock.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Full-screen website viewer for pinned website shortcuts.
 *
 * Fire TV remotes have no pointer, so a D-pad driven cursor is shown by default:
 * arrows move it (scrolling the page at the edges), Select taps, Menu toggles between the
 * cursor and the page's own D-pad focus navigation, Back goes back in history then closes.
 * The Glass Remote phone app can also move the pointer like a touchpad ([PointerServer]).
 */
class WebViewActivity : Activity(), PointerServer.Listener {

    private val pointerServer = PointerServer(this)

    private var webView: WebView? = null
    private lateinit var root: FrameLayout
    private lateinit var cursorView: CursorView
    private lateinit var hintView: TextView

    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    private var cursorMode = true
    private var cursorX = 0f
    private var cursorY = 0f
    private var tapDownTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val url = intent.getStringExtra(EXTRA_URL)?.let(WebShortcutStore::normalizeUrl)
        if (url == null) {
            Toast.makeText(this, "Invalid website address", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val created = runCatching { WebView(this) }.getOrNull()
        if (created == null) {
            Toast.makeText(this, "Android System WebView is missing or disabled", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        webView = created
        configureWebView(created)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(created, matchParent())
        cursorView = CursorView(this)
        root.addView(cursorView, matchParent())
        hintView = buildHint()
        root.addView(hintView)
        setContentView(root)

        root.post {
            cursorX = root.width / 2f
            cursorY = root.height / 2f
            cursorView.moveTo(cursorX, cursorY)
        }
        showHint(intent.getStringExtra(EXTRA_TITLE))

        if (savedInstanceState != null) {
            created.restoreState(savedInstanceState)
        } else {
            created.loadUrl(url)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            setSupportMultipleWindows(false)
        }
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setBackgroundColor(Color.BLACK)

        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                if (scheme == "http" || scheme == "https") return false
                // intent:, market:, mailto: etc. — hand off to another app if one exists.
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                return true
            }
        }

        view.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(customView: View, callback: CustomViewCallback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                fullscreenView = customView
                fullscreenCallback = callback
                root.addView(customView, matchParent())
                cursorView.visibility = View.GONE
            }

            override fun onHideCustomView() {
                exitFullscreenVideo()
            }
        }
    }

    private fun exitFullscreenVideo() {
        val custom = fullscreenView ?: return
        root.removeView(custom)
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        cursorView.visibility = if (cursorMode) View.VISIBLE else View.GONE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val view = webView ?: return super.dispatchKeyEvent(event)

        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP) handleBack(view)
                return true
            }

            KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_UP) toggleCursorMode()
                return true
            }
        }

        if (!cursorMode || fullscreenView != null) return super.dispatchKeyEvent(event)

        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN) moveCursor(view, event)
                true
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                        tapDownTime = SystemClock.uptimeMillis()
                        dispatchTouch(view, MotionEvent.ACTION_DOWN)
                    }

                    KeyEvent.ACTION_UP -> dispatchTouch(view, MotionEvent.ACTION_UP)
                }
                true
            }

            else -> super.dispatchKeyEvent(event)
        }
    }

    private fun handleBack(view: WebView) {
        when {
            fullscreenView != null -> exitFullscreenVideo()
            view.canGoBack() -> view.goBack()
            else -> finish()
        }
    }

    private fun toggleCursorMode() {
        cursorMode = !cursorMode
        cursorView.visibility = if (cursorMode && fullscreenView == null) View.VISIBLE else View.GONE
        if (!cursorMode) webView?.requestFocus()
        Toast.makeText(
            this,
            if (cursorMode) "Pointer mode" else "D-pad mode (page navigation)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun moveCursor(view: WebView, event: KeyEvent) {
        val step = dp(14) + minOf(event.repeatCount, 20) * dp(4).toFloat()
        var dx = 0f
        var dy = 0f
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> dy = -step
            KeyEvent.KEYCODE_DPAD_DOWN -> dy = step
            KeyEvent.KEYCODE_DPAD_LEFT -> dx = -step
            KeyEvent.KEYCODE_DPAD_RIGHT -> dx = step
        }
        moveCursorBy(view, dx, dy)
    }

    private fun moveCursorBy(view: WebView, dx: Float, dy: Float) {
        val edge = dp(24).toFloat()
        val maxX = (root.width - 1).toFloat()
        val maxY = (root.height - 1).toFloat()
        val nextX = cursorX + dx
        val nextY = cursorY + dy
        // Scroll the page instead of moving the pointer once it reaches the screen edge.
        val scrollX = when {
            nextX < edge -> (nextX - edge).toInt()
            nextX > maxX - edge -> (nextX - (maxX - edge)).toInt()
            else -> 0
        }
        val scrollY = when {
            nextY < edge -> (nextY - edge).toInt()
            nextY > maxY - edge -> (nextY - (maxY - edge)).toInt()
            else -> 0
        }
        if (scrollX != 0 || scrollY != 0) scrollPage(view, scrollX, scrollY)

        cursorX = nextX.coerceIn(edge, maxX - edge)
        cursorY = nextY.coerceIn(edge, maxY - edge)
        cursorView.moveTo(cursorX, cursorY)
    }

    @Suppress("DEPRECATION")
    private fun scrollPage(view: WebView, dx: Int, dy: Int) {
        // Pages that scroll the whole document move with the WebView itself; pages that scroll
        // an inner panel (web apps, dashboards) need that panel scrolled via JavaScript.
        val scale = view.scale.takeIf { it > 0f } ?: 1f
        val beforeX = view.scrollX
        val beforeY = view.scrollY
        view.scrollBy(dx, dy)
        if (view.scrollX != beforeX || view.scrollY != beforeY) return
        view.evaluateJavascript(
            "(function(){var e=document.elementFromPoint(${cursorX / scale},${cursorY / scale});" +
                "while(e&&e!==document.documentElement){var s=getComputedStyle(e);" +
                "if((/(auto|scroll)/).test(s.overflowY+s.overflowX)&&" +
                "(e.scrollHeight>e.clientHeight||e.scrollWidth>e.clientWidth))" +
                "{e.scrollBy(${dx / scale},${dy / scale});return;}e=e.parentElement;}" +
                "window.scrollBy(${dx / scale},${dy / scale});})()",
            null
        )
    }

    private fun dispatchTouch(view: WebView, action: Int) {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val rootLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        val x = cursorX + rootLocation[0] - location[0]
        val y = cursorY + rootLocation[1] - location[1]
        val down = if (tapDownTime > 0L) tapDownTime else SystemClock.uptimeMillis()
        val motion = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        view.dispatchTouchEvent(motion)
        motion.recycle()
        if (action == MotionEvent.ACTION_UP) tapDownTime = 0L
    }

    // ------------------------------------------------------------------ phone touchpad

    /** Phone touchpad units are dp on the phone; scale them up to feel right on a big screen. */
    private fun touchpadScale(): Float = resources.displayMetrics.density * TOUCHPAD_GAIN

    private fun showPointerForTouchpad(): WebView? {
        val view = webView ?: return null
        if (fullscreenView != null) return null
        if (!cursorMode) {
            cursorMode = true
            cursorView.visibility = View.VISIBLE
        }
        return view
    }

    override fun onPointerMove(dx: Float, dy: Float) {
        val view = showPointerForTouchpad() ?: return
        val scale = touchpadScale()
        moveCursorBy(view, dx * scale, dy * scale)
    }

    override fun onPointerScroll(dx: Float, dy: Float) {
        val view = showPointerForTouchpad() ?: return
        val scale = touchpadScale()
        scrollPage(view, (dx * scale).toInt(), (dy * scale).toInt())
    }

    override fun onPointerClick() {
        val view = showPointerForTouchpad() ?: return
        tapDownTime = SystemClock.uptimeMillis()
        dispatchTouch(view, MotionEvent.ACTION_DOWN)
        dispatchTouch(view, MotionEvent.ACTION_UP)
    }

    private fun buildHint(): TextView = TextView(this).apply {
        textSize = 13f
        setTextColor(Color.parseColor("#DCE4EE"))
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = UiTheme.pillButton(context, false)
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(18) }
        visibility = View.GONE
    }

    private fun showHint(title: String?) {
        val prefix = title?.takeIf { it.isNotBlank() }?.let { "$it  ·  " }.orEmpty()
        hintView.text = "${prefix}Arrows move pointer  ·  Select = click  ·  Menu = D-pad mode  ·  Back = back"
        hintView.visibility = View.VISIBLE
        hintView.alpha = 1f
        hintView.animate().alpha(0f).setStartDelay(4_000L).setDuration(600L)
            .withEndAction { hintView.visibility = View.GONE }
            .start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        webView?.onResume()
        pointerServer.start()
    }

    override fun onPause() {
        isVisible = false
        pointerServer.stop()
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT
    )

    /** Draws the on-screen pointer. */
    private class CursorView(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6FFFFFF")
            style = Paint.Style.FILL
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CC0B1220")
            style = Paint.Style.STROKE
            strokeWidth = context.dp(3).toFloat()
        }
        private val radius = context.dp(11).toFloat()
        private var x = -100f
        private var y = -100f

        init {
            isFocusable = false
            isClickable = false
        }

        fun moveTo(nx: Float, ny: Float) {
            x = nx
            y = ny
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawCircle(x, y, radius, fill)
            canvas.drawCircle(x, y, radius, ring)
        }
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"

        /** True while the viewer is in front; [HomeRedirectService] then leaves the Menu key alone. */
        @Volatile
        var isVisible: Boolean = false
            private set

        /** Pointer travel per phone dp, before the TV's own density is applied. */
        private const val TOUCHPAD_GAIN = 1.6f

        fun intentFor(context: Context, url: String, title: String?): Intent =
            Intent(context, WebViewActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
