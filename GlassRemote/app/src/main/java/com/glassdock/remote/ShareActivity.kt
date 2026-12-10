package com.glassdock.remote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Share target ("Send to TV"): open the shared link on the TV or pin it to Glass Dock's Home. */
class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        val url = Commands.extractUrl(sharedText)
        if (url == null) {
            Toast.makeText(this, "No web link found in what you shared", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() && it.length <= 60 }

        val status = Ui.body(this, TvConnection.savedHost(this)?.let { "TV: $it" } ?: "No TV set up yet — open Glass Remote first.", 12.5f)
        val buttons = mutableListOf<TextView>()
        fun send(pin: Boolean) {
            buttons.forEach { it.isEnabled = false }
            status.text = "Sending to your TV…"
            LinkSender.send(this, url, pin, subject) { ok ->
                if (ok) {
                    finish()
                } else {
                    status.text = "Didn't work — check the TV is on and connected to Wi-Fi."
                    buttons.forEach { it.isEnabled = true }
                }
            }
        }

        val card = Ui.vertical(this).apply {
            background = Ui.card(context, 22)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(Ui.title(context, "Send to TV", 19f))
            addView(TextView(context).apply {
                text = url
                textSize = 13f
                setTextColor(Ui.ACCENT)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, Ui.matchWidth(context, 6))
            addView(status, Ui.matchWidth(context, 6))

            val smartApp = Commands.smartLink(url)?.appName
            val open = Ui.button(context, smartApp?.let { "Open in $it on TV" } ?: "Open on TV", primary = true) { send(pin = false) }
            val pin = Ui.button(context, "Pin to TV Home") { send(pin = true) }
            val cancel = Ui.button(context, "Cancel") { finish() }
            buttons += listOf(open, pin)
            addView(open, Ui.matchWidth(context, 16))
            addView(pin, Ui.matchWidth(context, 8))
            addView(cancel, Ui.matchWidth(context, 8))
        }
        setContentView(card, LinearLayout.LayoutParams(dp(320), LinearLayout.LayoutParams.WRAP_CONTENT))
    }
}
