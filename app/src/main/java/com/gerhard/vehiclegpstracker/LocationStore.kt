package com.gerhard.vehiclegpstracker

import android.location.Location
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-memory only. The list is intentionally not persisted to disk. */
object LocationStore {
    private const val MIN_MOVEMENT_METERS = 10f
    private val mutablePoints = MutableStateFlow<List<LocationPoint>>(emptyList())
    val points = mutablePoints.asStateFlow()

    @Synchronized
    fun addIfMoved(location: Location): Boolean {
        val previous = mutablePoints.value.lastOrNull()
        if (previous != null) {
            val distance = FloatArray(1)
            Location.distanceBetween(
                previous.latitude, previous.longitude,
                location.latitude, location.longitude,
                distance
            )
            if (distance[0] < MIN_MOVEMENT_METERS) return false
        }

        val point = LocationPoint(
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMeters = if (location.hasAltitude()) location.altitude else 0.0,
            speedKmh = if (location.hasSpeed()) location.speed * 3.6 else 0.0,
            bearingDegrees = if (location.hasBearing()) location.bearing else 0f,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else -1f,
            recordedAtMillis = location.time
        )
        mutablePoints.value = listOf(point) + mutablePoints.value
        return true
    }

    fun clear() {
        mutablePoints.value = emptyList()
    }
}
