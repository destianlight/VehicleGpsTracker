package com.gerhard.vehiclegpstracker

data class LocationPoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double,
    val speedKmh: Double,
    val bearingDegrees: Float,
    val accuracyMeters: Float,
    val recordedAtMillis: Long
)
