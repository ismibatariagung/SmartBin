package com.smartbin.monitoring.ui.homeowner

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.smartbin.monitoring.R
import com.smartbin.monitoring.model.HistoryLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(private var logs: List<HistoryLog>) :
    RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder>() {

    inner class HistoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val indicator   : View     = itemView.findViewById(R.id.viewIndicator)
        val tvStatus    : TextView = itemView.findViewById(R.id.tvStatus)
        val tvNote      : TextView = itemView.findViewById(R.id.tvNote)
        val tvGasPpm    : TextView = itemView.findViewById(R.id.tvGasPpm)
        val tvTime      : TextView = itemView.findViewById(R.id.tvTime)
        val tvBinType   : TextView = itemView.findViewById(R.id.tvBinType)
        val tvFillInfo  : TextView = itemView.findViewById(R.id.tvFillInfo)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_history, parent, false)
        return HistoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        val log   = logs[position]
        val color = when (log.status) {
            "BERBAHAYA" -> Color.parseColor("#C62828")
            "WASPADA"   -> Color.parseColor("#F57F17")
            else        -> Color.parseColor("#2E7D32")
        }

        holder.indicator.setBackgroundColor(color)
        holder.tvStatus.text  = log.status
        holder.tvStatus.setTextColor(color)
        holder.tvNote.text    = log.note

        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        holder.tvTime.text = sdf.format(Date(log.timestamp * 1000))

        if (log.binType == "outdoor") {
            holder.tvBinType.text       = "🗑 Luar Ruangan"
            holder.tvGasPpm.text        = "Gas: ${"%.1f".format(log.gasPpm)} ppm"
            holder.tvFillInfo.visibility = View.VISIBLE
            holder.tvFillInfo.text      = "Volume: ${log.fillPercent}%  |  Jarak: ${"%.1f".format(log.distanceCm)} cm"
        } else {
            holder.tvBinType.text       = "🏠 Dalam Ruangan"
            holder.tvGasPpm.text        = "Gas: ${"%.1f".format(log.gasPpm)} ppm"
            holder.tvFillInfo.visibility = View.GONE
        }
    }

    override fun getItemCount() = logs.size

    fun updateData(newLogs: List<HistoryLog>) {
        logs = newLogs
        notifyDataSetChanged()
    }
}