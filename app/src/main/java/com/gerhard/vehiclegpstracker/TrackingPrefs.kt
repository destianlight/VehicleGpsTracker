package com.gerhard.vehiclegpstracker

import android.content.Context

object TrackingPrefs {
    private const val FILE_NAME = "tracker_settings"
    private const val KEY_TRACKING_ENABLED = "tracking_enabled"

    fun isTrackingEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TRACKING_ENABLED, false)

    fun setTrackingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_TRACKING_ENABLED, enabled).apply()
    }
}
