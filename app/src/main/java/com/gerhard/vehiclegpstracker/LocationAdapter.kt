package com.gerhard.vehiclegpstracker

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LocationAdapter : RecyclerView.Adapter<LocationAdapter.PointViewHolder>() {
    private var items: List<LocationPoint> = emptyList()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.getDefault())

    fun submit(points: List<LocationPoint>) {
        items = points
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PointViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(android.R.layout.simple_list_item_2, parent, false)
        return PointViewHolder(view)
    }

    override fun onBindViewHolder(holder: PointViewHolder, position: Int) = holder.bind(items[position])
    override fun getItemCount(): Int = items.size

    inner class PointViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(android.R.id.text1)
        private val detail: TextView = view.findViewById(android.R.id.text2)

        fun bind(point: LocationPoint) {
            title.text = "${point.latitude}, ${point.longitude}"
            val altitude = String.format(Locale.getDefault(), "%.1f m", point.altitudeMeters)
            val speed = String.format(Locale.getDefault(), "%.1f km/h", point.speedKmh)
            val accuracy = if (point.accuracyMeters >= 0) String.format(Locale.getDefault(), "±%.1f m", point.accuracyMeters) else "unknown"
            detail.text = "${dateFormat.format(Date(point.recordedAtMillis))}  ·  Alt $altitude  ·  $speed  ·  GPS $accuracy"
        }
    }
}
