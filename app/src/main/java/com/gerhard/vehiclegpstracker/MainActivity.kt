package com.gerhard.vehiclegpstracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private lateinit var countText: TextView
    private lateinit var emptyText: TextView
    private lateinit var adapter: LocationAdapter

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasLocationPermission()
        if (granted) startTracking() else toast("Location permission is required to track the vehicle.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        countText = findViewById(R.id.countText)
        emptyText = findViewById(R.id.emptyText)
        adapter = LocationAdapter()

        findViewById<RecyclerView>(R.id.locationList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        findViewById<Button>(R.id.startButton).setOnClickListener {
            if (hasLocationPermission()) startTracking() else requestLocationPermissions()
        }
        findViewById<Button>(R.id.stopButton).setOnClickListener { stopTracking() }
        findViewById<Button>(R.id.backgroundButton).setOnClickListener { showBackgroundPermissionHelp() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                LocationStore.points.collect { points ->
                    adapter.submit(points)
                    countText.text = "${points.size} recorded positions · 10 m movement filter"
                    emptyText.visibility = if (points.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun requestLocationPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.POST_NOTIFICATIONS
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun startTracking() {
        if (!hasLocationPermission()) {
            requestLocationPermissions()
            return
        }
        TrackingPrefs.setTrackingEnabled(this, true)
        val intent = Intent(this, LocationService::class.java).apply { action = LocationService.ACTION_START }
        ContextCompat.startForegroundService(this, intent)
        updateStatus(true)
        toast("GPS tracking started")
    }

    private fun stopTracking() {
        TrackingPrefs.setTrackingEnabled(this, false)
        val intent = Intent(this, LocationService::class.java).apply { action = LocationService.ACTION_STOP }
        startService(intent)
        updateStatus(false)
        toast("GPS tracking stopped")
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun showBackgroundPermissionHelp() {
        AlertDialog.Builder(this)
            .setTitle("Allow background location")
            .setMessage("To let tracking resume after a phone reboot, Android needs background location access. On the next screen, open Permissions → Location and choose ‘Allow all the time’ if your Android version offers it. You can still start tracking without this, but automatic reboot recovery may not work.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open app settings") { _, _ ->
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"))
                startActivity(intent)
            }
            .show()
    }

    private fun updateStatus(forceRunning: Boolean? = null) {
        val running = forceRunning ?: TrackingPrefs.isTrackingEnabled(this)
        statusText.text = if (running) {
            "● Tracking enabled · GPS requested every 60 seconds"
        } else {
            "Tracking stopped"
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
