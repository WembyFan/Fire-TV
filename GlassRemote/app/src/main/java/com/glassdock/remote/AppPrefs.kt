package com.glassdock.remote

import android.content.Context

/** The phone app's own settings (Setup tab › This phone). */
object AppPrefs {

    private const val PREFS = "glass_remote"
    private const val KEY_NOTIFICATION = "notification_remote"
    private const val KEY_VOLUME_KEYS = "volume_keys"
    private const val KEY_TOUCHPAD = "touchpad_mode"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Remote controls in the notification shade and on the lock screen while connected. */
    fun notificationRemote(context: Context): Boolean = prefs(context).getBoolean(KEY_NOTIFICATION, true)
    fun setNotificationRemote(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_NOTIFICATION, on).apply()

    /** The phone's volume buttons change the TV's volume while the Remote tab is open. */
    fun volumeKeys(context: Context): Boolean = prefs(context).getBoolean(KEY_VOLUME_KEYS, true)
    fun setVolumeKeys(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_VOLUME_KEYS, on).apply()

    /** The Remote tab shows the touchpad instead of the arrow buttons. */
    fun touchpadMode(context: Context): Boolean = prefs(context).getBoolean(KEY_TOUCHPAD, false)
    fun setTouchpadMode(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_TOUCHPAD, on).apply()
}
