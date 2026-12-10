package com.glassdock.remote

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

/** Dark "glass" styling shared by the phone app's screens (matches Glass Dock). */
object Ui {
    val TEXT = Color.parseColor("#EEF2F6")
    val SUBTLE = Color.parseColor("#8A99AD")
    val ACCENT = Color.parseColor("#38BDF8")
    val OK = Color.parseColor("#34D399")
    val WARN = Color.parseColor("#FBBF24")
    val ERROR = Color.parseColor("#F87171")

    fun card(context: Context, radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        cornerRadius = context.dp(radiusDp).toFloat()
        setColor(Color.parseColor("#B3111A2B"))
        setStroke(context.dp(1), Color.parseColor("#22FFFFFF"))
    }

    private fun fill(context: Context, color: String, radius: Float, stroke: String? = null) =
        GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.parseColor(color))
            if (stroke != null) setStroke(context.dp(1), Color.parseColor(stroke))
        }

    private fun pressable(context: Context, normal: String, pressed: String, radius: Float, stroke: String?) =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), fill(context, pressed, radius, stroke))
            addState(intArrayOf(-android.R.attr.state_enabled), fill(context, "#1A1F2937", radius, stroke))
            addState(intArrayOf(), fill(context, normal, radius, stroke))
        }

    fun title(context: Context, text: String, sizeSp: Float = 20f) = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(TEXT)
    }

    fun body(context: Context, text: String, sizeSp: Float = 13.5f, color: Int = SUBTLE) = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
    }

    /** A rounded action button. [primary] uses the accent colour. */
    fun button(context: Context, label: String, primary: Boolean = false, onClick: () -> Unit) =
        TextView(context).apply {
            text = label
            textSize = 14.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (primary) Color.parseColor("#04121F") else TEXT)
            val radius = context.dp(14).toFloat()
            background = if (primary) {
                pressable(context, "#FF38BDF8", "#FF7DD3FC", radius, null)
            } else {
                pressable(context, "#FF1B2436", "#FF2A364F", radius, "#26FFFFFF")
            }
            setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            isClickable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }

    /**
     * A remote key. Fires on touch-down for instant feel; with [repeat], keeps firing while held
     * (D-pad scrolling).
     */
    @SuppressLint("ClickableViewAccessibility")
    fun remoteKey(
        context: Context,
        label: String,
        sizeDp: Int,
        textSp: Float = 18f,
        round: Boolean = true,
        repeat: Boolean = false,
        onPress: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        textSize = textSp
        gravity = Gravity.CENTER
        setTextColor(TEXT)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        val radius = if (round) context.dp(sizeDp).toFloat() else context.dp(16).toFloat()
        background = pressable(context, "#FF151D2C", "#FF38BDF8", radius, "#2EFFFFFF")
        layoutParams = LinearLayout.LayoutParams(context.dp(sizeDp), context.dp(sizeDp))
        contentDescription = label
        isClickable = true

        val handler = Handler(Looper.getMainLooper())
        val repeater = object : Runnable {
            override fun run() {
                onPress()
                handler.postDelayed(this, 110L)
            }
        }
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onPress()
                    if (repeat) handler.postDelayed(repeater, 420L)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    handler.removeCallbacks(repeater)
                    if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    true
                }

                else -> true
            }
        }
        setOnClickListener { /* handled on touch-down */ }
    }

    fun field(context: Context, hint: String, uri: Boolean = false, multiLine: Boolean = false) =
        EditText(context).apply {
            this.hint = hint
            textSize = 15f
            setTextColor(TEXT)
            setHintTextColor(Color.parseColor("#5B6B80"))
            background = fill(context, "#FF0D1422", context.dp(12).toFloat(), "#33FFFFFF")
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            inputType = when {
                uri -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (!multiLine) isSingleLine = true
        }

    fun row(context: Context, gapDp: Int = 10, vararg children: View): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            children.forEachIndexed { index, child ->
                val lp = (child.layoutParams as? LinearLayout.LayoutParams)
                    ?: LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                if (index > 0) lp.marginStart = context.dp(gapDp)
                addView(child, lp)
            }
        }

    fun vertical(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun spacer(context: Context, heightDp: Int) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, context.dp(heightDp))
    }

    fun matchWidth(context: Context, topMarginDp: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = context.dp(topMarginDp) }
}
