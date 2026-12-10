package com.glassdock.remote

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import android.widget.Toast

/**
 * Keeps the remote in the notification shade and on the lock screen while the phone is
 * connected to the TV. Holding the connection open needs a foreground service, which is what
 * makes the notification stay. It goes away on its own when the connection drops, the phone
 * leaves the network, or nothing has been pressed for [IDLE_TIMEOUT_MS].
 */
class RemoteService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val stateListener: (TvState) -> Unit = { state ->
        when (state) {
            is TvState.Connected -> refreshNotification()
            else -> stopSelf()
        }
    }
    private val idleCheck = object : Runnable {
        override fun run() {
            val idle = SystemClock.elapsedRealtime() - TvConnection.lastUsedAt
            if (idle >= IDLE_TIMEOUT_MS && !MainActivity.isVisible) {
                stopSelf()
                return
            }
            main.postDelayed(this, 60_000L)
        }
    }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
        TvConnection.addListener(stateListener)
        main.postDelayed(idleCheck, 60_000L)
        val cm = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                // Off the home Wi-Fi: the TV can't be reached, so don't keep a dead remote around.
                main.post { stopSelf() }
            }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }.onSuccess { networkCallback = callback }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!showNotification()) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        TvConnection.removeListener(stateListener)
        main.removeCallbacksAndMessages(null)
        networkCallback?.let { runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it) } }
        super.onDestroy()
    }

    private fun showNotification(): Boolean {
        val state = TvConnection.state as? TvState.Connected ?: return false
        val notification = buildNotification(state)
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess
    }

    private fun refreshNotification() {
        val state = TvConnection.state as? TvState.Connected ?: return
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: TvState.Connected): Notification {
        val small = RemoteViews(packageName, R.layout.notification_remote)
        val big = RemoteViews(packageName, R.layout.notification_remote_big)
        for (views in listOf(small, big)) {
            views.setOnClickPendingIntent(R.id.n_back, action(Keys.BACK))
            views.setOnClickPendingIntent(R.id.n_rewind, action(Keys.MEDIA_REWIND))
            views.setOnClickPendingIntent(R.id.n_play, action(Keys.MEDIA_PLAY_PAUSE))
            views.setOnClickPendingIntent(R.id.n_forward, action(Keys.MEDIA_FAST_FORWARD))
            views.setOnClickPendingIntent(R.id.n_home, action(Keys.HOME))
        }
        big.setOnClickPendingIntent(R.id.n_vol_down, action(Keys.VOLUME_DOWN))
        big.setOnClickPendingIntent(R.id.n_mute, action(Keys.VOLUME_MUTE))
        big.setOnClickPendingIntent(R.id.n_vol_up, action(Keys.VOLUME_UP))
        big.setOnClickPendingIntent(R.id.n_sleep, action(Keys.SLEEP))
        big.setOnClickPendingIntent(R.id.n_close, action(RemoteActionReceiver.HIDE))

        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(R.drawable.ic_n_tv)
            .setContentTitle(state.model)
            .setContentText("Connected")
            .setSubText(state.model)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_SERVICE)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    private fun action(code: Int): PendingIntent = PendingIntent.getBroadcast(
        this, code,
        Intent(this, RemoteActionReceiver::class.java).putExtra(RemoteActionReceiver.EXTRA_KEY, code),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    companion object {
        private const val CHANNEL_ID = "remote"
        private const val NOTIFICATION_ID = 1
        private const val IDLE_TIMEOUT_MS = 30 * 60_000L

        fun canShow(context: Context): Boolean =
            AppPrefs.notificationRemote(context) && (Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

        /** Shows the notification remote. Call while the app is on screen (Android's rule). */
        fun start(context: Context) {
            if (!canShow(context) || !TvConnection.isConnected) return
            runCatching {
                val intent = Intent(context, RemoteService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RemoteService::class.java))
        }

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val channel = NotificationChannel(CHANNEL_ID, "TV remote", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Remote buttons in the notification shade while connected to your TV"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }
}

/** Handles the notification's buttons. */
class RemoteActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getIntExtra(EXTRA_KEY, -1)
        if (code == HIDE) {
            RemoteService.stop(context)
            return
        }
        if (code < 0) return
        val pending = goAsync()
        TvConnection.ensureConnected(context.applicationContext) { ok ->
            if (ok) TvConnection.pressKey(code)
            else Toast.makeText(context.applicationContext, "Couldn't reach your TV", Toast.LENGTH_SHORT).show()
            pending.finish()
        }
    }

    companion object {
        const val EXTRA_KEY = "key"
        const val HIDE = 100_000
    }
}

/** Shared behaviour for the Quick Settings tiles: one tap = one remote key. */
abstract class KeyTileService(private val keyCode: Int) : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (TvConnection.savedHost(this@KeyTileService) != null) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext
        TvConnection.ensureConnected(app) { ok ->
            if (ok) {
                TvConnection.pressKey(keyCode)
            } else {
                Toast.makeText(app, "Couldn't reach your TV. Open Glass Remote to connect.", Toast.LENGTH_LONG).show()
            }
        }
    }
}

class PlayPauseTileService : KeyTileService(Keys.MEDIA_PLAY_PAUSE)

class SleepTileService : KeyTileService(Keys.SLEEP)
