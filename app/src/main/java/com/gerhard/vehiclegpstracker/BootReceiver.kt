package com.gerhard.vehiclegpstracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!TrackingPrefs.isTrackingEnabled(context)) return

        try {
            val serviceIntent = Intent(context, LocationService::class.java).apply {
                action = LocationService.ACTION_START
            }
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: Exception) {
            // Android/manufacturer background-start restrictions may prevent automatic recovery.
            Log.e("VehicleGpsTracker", "Could not restart tracking after boot", e)
        }
    }
}
