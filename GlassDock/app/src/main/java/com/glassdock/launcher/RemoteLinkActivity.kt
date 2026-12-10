package com.glassdock.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast

/**
 * Entry point for links sent from the Glass Remote phone app (over ADB):
 *
 *   am start -n com.glassdock.launcher/.RemoteLinkActivity \
 *       --es url 'https://example.com' --es mode open|pin [--es title 'Name']
 *
 * "open" shows the page in [WebViewActivity]; "pin" saves it as a Pinned Website and adds a
 * Home tile. Has no UI of its own.
 *
 * The phone also uses it to exchange data through [PhoneBridge] (`--es mode` apps, backup,
 * prepare or restore); those modes take no url.
 */
class RemoteLinkActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (handleBridgeMode(intent.getStringExtra(EXTRA_MODE))) {
            finish()
            return
        }
        val rawUrl = intent.getStringExtra(EXTRA_URL) ?: intent.dataString
        val url = rawUrl?.let(WebShortcutStore::normalizeUrl)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()

        when {
            url == null -> toast("Glass Dock: that link isn't a valid web address")
            intent.getStringExtra(EXTRA_MODE) == MODE_PIN -> pin(title, url)
            else -> startActivity(WebViewActivity.intentFor(this, url, title.ifBlank { null }))
        }
        finish()
    }

    /** Returns true if [mode] was a data request from the phone rather than a link. */
    private fun handleBridgeMode(mode: String?): Boolean {
        when (mode) {
            MODE_APPS -> PhoneBridge.exportApps(this)
            MODE_BACKUP -> PhoneBridge.exportBackup(this)
            MODE_PREPARE -> PhoneBridge.exchangeDir(this)
            MODE_RESTORE -> {
                PhoneBridge.importBackup(this)
                    .onSuccess {
                        toast("Glass Dock: settings restored from your phone")
                        // Settings are cached in memory across the app: restart so Home, the
                        // screensaver and the remote buttons all pick up the restored values.
                        startActivity(
                            Intent(this, HomeActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        )
                        Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 1_500L)
                    }
                    .onFailure { toast("Glass Dock: couldn't restore — ${it.message}") }
            }
            else -> return false
        }
        return true
    }

    private fun pin(title: String, url: String) {
        val existing = WebShortcutStore.load(this).firstOrNull { it.url == url }
        val shortcut = existing ?: WebShortcutStore.add(this, title, url)
        if (shortcut == null) {
            toast("Glass Dock: max ${WebShortcutStore.MAX_SHORTCUTS} websites — remove one in Settings")
            return
        }
        val app = WebShortcutStore.toAppSpec(shortcut)
        val message = when {
            FavoritesStore.isFavorite(this, app) -> "${shortcut.title} is already on Home"
            FavoritesStore.toggleFavorite(this, app) == FavoriteToggleResult.LIMIT_REACHED ->
                "Saved ${shortcut.title}, but Home is full — pin it from Settings › Pinned Websites"
            else -> "Pinned ${shortcut.title} to Home"
        }
        toast(message)
        startActivity(
            Intent(this, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }

    private fun toast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MODE = "mode"
        const val MODE_PIN = "pin"
        const val MODE_APPS = "apps"
        const val MODE_BACKUP = "backup"
        const val MODE_PREPARE = "prepare"
        const val MODE_RESTORE = "restore"
    }
}
