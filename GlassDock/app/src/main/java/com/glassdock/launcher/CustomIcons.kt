package com.glassdock.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

class GeminiLogoView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()
        val cx = wf / 2f
        val cy = hf / 2f

        paint.shader = LinearGradient(
            0f, 0f, wf, hf,
            intArrayOf(
                Color.parseColor("#4285F4"),
                Color.parseColor("#9B72CB"),
                Color.parseColor("#D96570")
            ),
            null, Shader.TileMode.CLAMP
        )
        path.reset()
        path.moveTo(cx, 0f)
        path.quadTo(cx, cy, wf, cy)
        path.quadTo(cx, cy, cx, hf)
        path.quadTo(cx, cy, 0f, cy)
        path.quadTo(cx, cy, cx, 0f)
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        canvas.drawPath(path, paint)
    }
}

class AppIconView(
    context: Context,
    private val iconId: String,
    private val label: String = ""
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f

        when (iconId) {
            "prime" -> drawPrime(canvas, w, cx, cy)
            "disney" -> drawDisney(canvas, w, h, cx, cy)
            "netflix" -> drawLetter(canvas, "N", Color.parseColor("#E50914"), w * 0.54f, cx, cy + w * 0.19f)
            "youtube" -> drawPlayTriangle(canvas, cx, cy, w * 0.20f)
            "zdf" -> drawZdf(canvas, w, cx, cy)
            "ard" -> drawArd(canvas, w, cx, cy)
            "pro7" -> drawPro7(canvas, w, h, cx, cy)
            "joyn" -> drawJoyn(canvas, w, cx, cy)
            "rtl" -> drawLetter(canvas, "RTL+", Color.WHITE, w * 0.28f, cx, cy + w * 0.10f)
            "expressvpn", "vpn" -> drawShield(canvas, w, h, cx)
            "plex" -> drawPlex(canvas, w, h, cx, cy)
            "jellyfin" -> drawJellyfin(canvas, w, h, cx, cy)
            "kodi" -> drawKodi(canvas, w, cx, cy)
            "smarttube" -> drawSmartTube(canvas, w, cx, cy)
            "stremio" -> drawStremio(canvas, w, h, cx, cy)
            "appletv" -> drawLetter(canvas, "tv+", Color.WHITE, w * 0.34f, cx, cy + w * 0.12f)
            "paramount" -> drawParamount(canvas, w, h, cx, cy)
            "max" -> drawLetter(canvas, "max", Color.WHITE, w * 0.30f, cx, cy + w * 0.10f)
            "dazn" -> drawDazn(canvas, w, cx, cy)
            "crunchyroll" -> drawCrunchyroll(canvas, w, cx, cy)
            "sky" -> drawLetter(canvas, "WOW", Color.WHITE, w * 0.27f, cx, cy + w * 0.10f)
            "arte" -> drawLetter(canvas, "arte", Color.WHITE, w * 0.30f, cx, cy + w * 0.10f)
            "spotify" -> drawSpotify(canvas, w, cx, cy)
            "twitch" -> drawTwitch(canvas, w, h, cx, cy)
            "vlc" -> drawVlc(canvas, w, h, cx)
            "livetv" -> drawLiveTv(canvas, w, h, cx, cy)
            "mediathek" -> drawMonogram(canvas, w, cx, cy, showBroadcastDot = true)
            WEBSITE_ICON_ID -> {
                drawMonogram(canvas, w, cx, cy, showBroadcastDot = false)
                drawGlobeBadge(canvas, w)
            }
            else -> drawMonogram(canvas, w, cx, cy, showBroadcastDot = false)
        }
    }

    private fun drawPrime(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        drawLetter(canvas, "prime", Color.WHITE, w * 0.28f, cx, cy + w * 0.02f)
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.055f
        paint.strokeCap = Paint.Cap.ROUND
        rect.set(w * 0.24f, cy - w * 0.08f, w * 0.76f, cy + w * 0.26f)
        canvas.drawArc(rect, 20f, 140f, false, paint)
    }

    private fun drawDisney(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        drawLetter(canvas, "D+", Color.WHITE, w * 0.34f, cx, cy + w * 0.14f)
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.045f
        paint.strokeCap = Paint.Cap.ROUND
        rect.set(w * 0.20f, h * 0.22f, w * 0.80f, h * 0.72f)
        canvas.drawArc(rect, 205f, 130f, false, paint)
    }

    private fun drawZdf(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        // Signature ZDF dot + bold wordmark
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        canvas.drawCircle(w * 0.24f, cy - w * 0.02f, w * 0.09f, paint)
        drawLetter(canvas, "ZDF", Color.WHITE, w * 0.28f, cx + w * 0.11f, cy + w * 0.10f)
    }

    private fun drawArd(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        canvas.drawCircle(cx, cy, w * 0.30f, paint)
        drawLetter(canvas, "1", Color.WHITE, w * 0.36f, cx, cy + w * 0.13f)
    }

    private fun drawPro7(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        // Iconic ProSieben geometric "7" wedge
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        path.reset()
        path.moveTo(w * 0.26f, h * 0.24f)
        path.lineTo(w * 0.74f, h * 0.24f)
        path.lineTo(w * 0.74f, h * 0.37f)
        path.lineTo(w * 0.48f, h * 0.76f)
        path.lineTo(w * 0.32f, h * 0.76f)
        path.lineTo(w * 0.56f, h * 0.38f)
        path.lineTo(w * 0.26f, h * 0.38f)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawJoyn(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        drawLetter(canvas, "joyn", Color.parseColor("#00E5A0"), w * 0.29f, cx, cy + w * 0.10f)
    }

    private fun drawPlayTriangle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        path.reset()
        path.moveTo(cx - r * 0.65f, cy - r)
        path.lineTo(cx + r * 1.05f, cy)
        path.lineTo(cx - r * 0.65f, cy + r)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawSmartTube(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        paint.color = Color.parseColor("#FF5252")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        rect.set(w * 0.18f, w * 0.26f, w * 0.82f, w * 0.74f)
        canvas.drawRoundRect(rect, w * 0.12f, w * 0.12f, paint)
        drawPlayTriangle(canvas, cx + w * 0.02f, cy, w * 0.13f)
    }

    private fun drawStremio(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeJoin = Paint.Join.ROUND
        val r = w * 0.30f
        path.reset()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + r, cy)
        path.lineTo(cx, cy + r)
        path.lineTo(cx - r, cy)
        path.close()
        canvas.drawPath(path, paint)
        drawPlayTriangle(canvas, cx + w * 0.02f, cy, w * 0.12f)
    }

    private fun drawParamount(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        // Stylized mountain peak + top arc
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.05f
        paint.strokeCap = Paint.Cap.ROUND
        rect.set(w * 0.22f, h * 0.22f, w * 0.78f, h * 0.76f)
        canvas.drawArc(rect, 200f, 140f, false, paint)

        paint.style = Paint.Style.FILL
        path.reset()
        path.moveTo(cx, h * 0.36f)
        path.lineTo(w * 0.72f, h * 0.72f)
        path.lineTo(w * 0.28f, h * 0.72f)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawDazn(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.055f
        rect.set(w * 0.20f, w * 0.20f, w * 0.80f, w * 0.80f)
        canvas.drawRoundRect(rect, w * 0.08f, w * 0.08f, paint)
        drawLetter(canvas, "DA", Color.WHITE, w * 0.22f, cx, cy - w * 0.02f)
        drawLetter(canvas, "ZN", Color.WHITE, w * 0.22f, cx, cy + w * 0.20f)
    }

    private fun drawCrunchyroll(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.07f
        canvas.drawCircle(cx, cy, w * 0.28f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx + w * 0.05f, cy, w * 0.14f, paint)
        paint.color = Color.parseColor("#F47521")
        canvas.drawCircle(cx + w * 0.10f, cy - w * 0.05f, w * 0.055f, paint)
    }

    private fun drawTwitch(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        path.reset()
        path.moveTo(w * 0.26f, h * 0.22f)
        path.lineTo(w * 0.76f, h * 0.22f)
        path.lineTo(w * 0.76f, h * 0.60f)
        path.lineTo(w * 0.62f, h * 0.72f)
        path.lineTo(w * 0.46f, h * 0.72f)
        path.lineTo(w * 0.36f, h * 0.80f)
        path.lineTo(w * 0.36f, h * 0.72f)
        path.lineTo(w * 0.24f, h * 0.72f)
        path.lineTo(w * 0.24f, h * 0.32f)
        path.close()
        canvas.drawPath(path, paint)

        // Two signature vertical eyes
        canvas.drawLine(w * 0.46f, h * 0.37f, w * 0.46f, h * 0.52f, paint)
        canvas.drawLine(w * 0.60f, h * 0.37f, w * 0.60f, h * 0.52f, paint)
    }

    private fun drawVlc(canvas: Canvas, w: Float, h: Float, cx: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        path.reset()
        path.moveTo(cx - w * 0.06f, h * 0.22f)
        path.lineTo(cx + w * 0.06f, h * 0.22f)
        path.lineTo(w * 0.72f, h * 0.74f)
        path.lineTo(w * 0.28f, h * 0.74f)
        path.close()
        canvas.drawPath(path, paint)
        canvas.drawLine(w * 0.22f, h * 0.74f, w * 0.78f, h * 0.74f, paint)
        canvas.drawLine(w * 0.39f, h * 0.48f, w * 0.61f, h * 0.48f, paint)
    }

    private fun drawLiveTv(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        rect.set(w * 0.20f, h * 0.30f, w * 0.80f, h * 0.74f)
        canvas.drawRoundRect(rect, w * 0.08f, w * 0.08f, paint)
        canvas.drawLine(cx - w * 0.14f, h * 0.20f, cx, h * 0.30f, paint)
        canvas.drawLine(cx + w * 0.14f, h * 0.20f, cx, h * 0.30f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy + h * 0.02f, w * 0.07f, paint)
    }

    private fun drawShield(canvas: Canvas, w: Float, h: Float, cx: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        path.reset()
        path.moveTo(cx, h * 0.20f)
        path.lineTo(w * 0.76f, h * 0.30f)
        path.lineTo(w * 0.72f, h * 0.62f)
        path.quadTo(cx, h * 0.82f, cx, h * 0.82f)
        path.quadTo(cx, h * 0.82f, w * 0.28f, h * 0.62f)
        path.lineTo(w * 0.24f, h * 0.30f)
        path.close()
        canvas.drawPath(path, paint)
        path.reset()
        path.moveTo(w * 0.40f, h * 0.44f)
        path.lineTo(cx, h * 0.62f)
        path.lineTo(w * 0.60f, h * 0.44f)
        canvas.drawPath(path, paint)
    }

    private fun drawPlex(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        paint.color = Color.parseColor("#E5A00D")
        paint.style = Paint.Style.FILL
        path.reset()
        path.moveTo(cx - w * 0.14f, h * 0.22f)
        path.lineTo(cx + w * 0.02f, h * 0.22f)
        path.lineTo(cx + w * 0.22f, cy)
        path.lineTo(cx + w * 0.02f, h * 0.78f)
        path.lineTo(cx - w * 0.14f, h * 0.78f)
        path.lineTo(cx + w * 0.06f, cy)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawJellyfin(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.07f
        paint.strokeJoin = Paint.Join.ROUND
        path.reset()
        path.moveTo(cx, h * 0.20f)
        path.lineTo(w * 0.78f, h * 0.74f)
        path.lineTo(w * 0.22f, h * 0.74f)
        path.close()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy + h * 0.09f, w * 0.10f, paint)
    }

    private fun drawKodi(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        val r = w * 0.28f
        path.reset()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + r, cy)
        path.lineTo(cx, cy + r)
        path.lineTo(cx - r, cy)
        path.close()
        canvas.drawPath(path, paint)
        drawLetter(canvas, "K", Color.WHITE, w * 0.30f, cx, cy + w * 0.11f)
    }

    private fun drawSpotify(canvas: Canvas, w: Float, cx: Float, cy: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        for (i in 0..2) {
            val offset = (i - 1) * 0.14f
            val span = w * (0.28f - i * 0.04f)
            rect.set(
                cx - span,
                cy + w * offset - w * 0.10f,
                cx + span,
                cy + w * offset + w * 0.22f
            )
            canvas.drawArc(rect, 215f, 110f, false, paint)
        }
    }

    private fun drawMonogram(
        canvas: Canvas,
        w: Float,
        cx: Float,
        cy: Float,
        showBroadcastDot: Boolean
    ) {
        val initials = buildInitials(label)
        val size = if (initials.length > 2) w * 0.30f else w * 0.36f
        drawLetter(canvas, initials, Color.WHITE, size, cx, cy + size * 0.35f)
        if (showBroadcastDot) {
            paint.color = Color.parseColor("#B3FFFFFF")
            paint.style = Paint.Style.FILL
            canvas.drawCircle(w * 0.78f, w * 0.22f, w * 0.06f, paint)
        }
    }

    private fun drawGlobeBadge(canvas: Canvas, w: Float) {
        val r = w * 0.10f
        val bx = w * 0.80f
        val by = w * 0.20f
        paint.color = Color.parseColor("#CCFFFFFF")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.025f
        canvas.drawCircle(bx, by, r, paint)
        rect.set(bx - r * 0.45f, by - r, bx + r * 0.45f, by + r)
        canvas.drawOval(rect, paint)
        canvas.drawLine(bx - r, by, bx + r, by, paint)
    }

    private fun drawLetter(
        canvas: Canvas,
        text: String,
        color: Int,
        size: Float,
        x: Float,
        y: Float
    ) {
        paint.color = color
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = BOLD_TYPEFACE
        paint.textSize = size
        canvas.drawText(text, x, y, paint)
    }

    private fun buildInitials(raw: String): String {
        val words = raw.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        return when {
            words.isEmpty() -> "?"
            words.size == 1 -> words[0].take(2).uppercase()
            else -> "${words[0].first()}${words[1].first()}".uppercase()
        }
    }

    companion object {
        private val BOLD_TYPEFACE = Typeface.create("sans-serif-medium", Typeface.BOLD)
        private val WHITESPACE_REGEX = Regex("\\s+")

        /** Icon id used for pinned website shortcuts (monogram + globe badge). */
        const val WEBSITE_ICON_ID = "website"

        val BRANDED_ICON_IDS = setOf(
            "prime", "disney", "netflix", "youtube",
            "zdf", "ard", "pro7", "joyn", "rtl",
            "expressvpn", "vpn",
            "plex", "jellyfin", "kodi", "smarttube", "stremio",
            "appletv", "paramount", "max", "dazn", "crunchyroll",
            "sky", "arte", "spotify", "twitch", "vlc", "livetv"
        )
    }
}

class UtilityIconView(context: Context, private val type: String) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DCE4EE")
    }
    private val rect = RectF()
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f) return
        val cx = w / 2f
        val cy = height / 2f
        when (type) {
            "apps" -> drawGrid(canvas, cx, cy, w)
            "wifi" -> drawWifi(canvas, cx, cy, w)
            "display" -> drawDisplay(canvas, cx, cy, w)
            "device" -> drawDevice(canvas, cx, cy, w)
            "bluetooth" -> drawBluetooth(canvas, cx, cy, w)
            "update" -> drawUpdate(canvas, cx, cy, w)
            "weather" -> drawWeather(canvas, cx, cy, w)
            "webhook" -> drawWebhook(canvas, cx, cy, w)
            "globe" -> drawGlobe(canvas, cx, cy, w)
            else -> drawGear(canvas, cx, cy, w)
        }
    }

    private fun drawGrid(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.FILL
        val gap = w * 0.15f
        val r = w * 0.045f
        for (row in -1..1) {
            for (col in -1..1) {
                canvas.drawCircle(cx + col * gap, cy + row * gap, r, paint)
            }
        }
    }

    private fun drawGear(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.065f
        paint.strokeCap = Paint.Cap.ROUND
        val innerR = w * 0.15f
        canvas.drawCircle(cx, cy, innerR, paint)
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val x1 = cx + (innerR * 1.15f * cos(angle)).toFloat()
            val y1 = cy + (innerR * 1.15f * sin(angle)).toFloat()
            val x2 = cx + (innerR * 1.65f * cos(angle)).toFloat()
            val y2 = cy + (innerR * 1.65f * sin(angle)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, paint)
        }
    }

    private fun drawWifi(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        for (factor in floatArrayOf(0.32f, 0.20f)) {
            val r = w * factor
            rect.set(cx - r, cy - r + w * 0.12f, cx + r, cy + r + w * 0.12f)
            canvas.drawArc(rect, 225f, 90f, false, paint)
        }
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy + w * 0.20f, w * 0.055f, paint)
    }

    private fun drawDisplay(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        rect.set(w * 0.20f, w * 0.24f, w * 0.80f, w * 0.64f)
        canvas.drawRoundRect(rect, w * 0.06f, w * 0.06f, paint)
        canvas.drawLine(cx - w * 0.14f, w * 0.76f, cx + w * 0.14f, w * 0.76f, paint)
    }

    private fun drawDevice(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        canvas.drawCircle(cx, cy, w * 0.28f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, w * 0.08f, paint)
    }

    private fun drawBluetooth(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        path.reset()
        path.moveTo(cx - w * 0.12f, cy - w * 0.12f)
        path.lineTo(cx + w * 0.14f, cy + w * 0.14f)
        path.lineTo(cx, cy + w * 0.28f)
        path.lineTo(cx, cy - w * 0.28f)
        path.lineTo(cx + w * 0.14f, cy - w * 0.14f)
        path.lineTo(cx - w * 0.12f, cy + w * 0.12f)
        canvas.drawPath(path, paint)
    }

    private fun drawUpdate(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.065f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawLine(cx, cy - w * 0.24f, cx, cy + w * 0.10f, paint)
        canvas.drawLine(cx - w * 0.13f, cy - w * 0.02f, cx, cy + w * 0.12f, paint)
        canvas.drawLine(cx + w * 0.13f, cy - w * 0.02f, cx, cy + w * 0.12f, paint)
        canvas.drawLine(cx - w * 0.20f, cy + w * 0.24f, cx + w * 0.20f, cy + w * 0.24f, paint)
    }

    private fun drawWeather(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        val r = w * 0.15f
        canvas.drawCircle(cx, cy, r, paint)
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val x1 = cx + (r * 1.45f * cos(angle)).toFloat()
            val y1 = cy + (r * 1.45f * sin(angle)).toFloat()
            val x2 = cx + (r * 1.95f * cos(angle)).toFloat()
            val y2 = cy + (r * 1.95f * sin(angle)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, paint)
        }
    }

    private fun drawWebhook(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        // Remote body
        rect.set(cx - w * 0.16f, cy - w * 0.10f, cx + w * 0.16f, cy + w * 0.32f)
        canvas.drawRoundRect(rect, w * 0.08f, w * 0.08f, paint)
        // Signal arcs above remote
        for (factor in floatArrayOf(0.28f, 0.17f)) {
            val r = w * factor
            rect.set(cx - r, cy - w * 0.10f - r, cx + r, cy - w * 0.10f + r)
            canvas.drawArc(rect, 225f, 90f, false, paint)
        }
        // D-pad / action dot on remote
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy + w * 0.06f, w * 0.045f, paint)
        canvas.drawCircle(cx, cy + w * 0.20f, w * 0.03f, paint)
    }

    private fun drawGlobe(canvas: Canvas, cx: Float, cy: Float, w: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.055f
        paint.strokeCap = Paint.Cap.ROUND
        val r = w * 0.26f
        canvas.drawCircle(cx, cy, r, paint)
        rect.set(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r)
        canvas.drawOval(rect, paint)
        canvas.drawLine(cx - r, cy, cx + r, cy, paint)
        canvas.drawLine(cx - r * 0.85f, cy - r * 0.5f, cx + r * 0.85f, cy - r * 0.5f, paint)
        canvas.drawLine(cx - r * 0.85f, cy + r * 0.5f, cx + r * 0.85f, cy + r * 0.5f, paint)
    }
}
