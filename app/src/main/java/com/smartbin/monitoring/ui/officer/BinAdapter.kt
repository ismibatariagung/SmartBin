package com.smartbin.monitoring.ui.officer

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.smartbin.monitoring.R
import com.smartbin.monitoring.model.TrashBin

class BinAdapter(private var bins: List<TrashBin>) :
    RecyclerView.Adapter<BinAdapter.BinViewHolder>() {

    inner class BinViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val viewIndicator : View     = itemView.findViewById(R.id.viewIndicator)
        val tvPriorityBadge: TextView = itemView.findViewById(R.id.tvPriorityBadge)
        val tvOwner        : TextView = itemView.findViewById(R.id.tvOwner)
        val tvLocation     : TextView = itemView.findViewById(R.id.tvLocation)
        val tvHouseNumber  : TextView = itemView.findViewById(R.id.tvHouseNumber)
        val tvType         : TextView = itemView.findViewById(R.id.tvType)
        val tvUnconfigured : TextView = itemView.findViewById(R.id.tvUnconfigured)
        val tvStatus       : TextView = itemView.findViewById(R.id.tvStatus)
        val tvGas          : TextView = itemView.findViewById(R.id.tvGas)
        val tvFill         : TextView = itemView.findViewById(R.id.tvFill)
        val tvAction       : TextView = itemView.findViewById(R.id.tvAction)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BinViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_bin, parent, false)
        return BinViewHolder(view)
    }

    override fun onBindViewHolder(holder: BinViewHolder, position: Int) {
        val bin = bins[position]

        val statusColor = when (bin.status) {
            "BERBAHAYA" -> Color.parseColor("#C62828")
            "WASPADA"   -> Color.parseColor("#F57F17")
            else        -> Color.parseColor("#2E7D32")
        }

        // Indikator warna kiri
        holder.viewIndicator.setBackgroundColor(statusColor)

        // Badge prioritas (nomor urut + label)
        val priorityLabel = when (bin.status) {
            "BERBAHAYA" -> "SEGERA ANGKUT"
            "WASPADA"   -> "PERLU PERHATIAN"
            else        -> "AMAN"
        }
        holder.tvPriorityBadge.text             = "#${position + 1}  $priorityLabel"
        holder.tvPriorityBadge.setTextColor(statusColor)

        // Info lokasi
        holder.tvOwner.text       = bin.ownerName.validOrDefault("Tidak diketahui")
        holder.tvLocation.text    = bin.location.validOrDefault("Alamat belum diatur")
        val houseNum = bin.houseNumber.validOrDefault("")
        holder.tvHouseNumber.text = if (houseNum.isNotEmpty()) "📍 $houseNum" else ""
        holder.tvHouseNumber.visibility = if (houseNum.isNotEmpty()) View.VISIBLE else View.GONE
        holder.tvType.text        = if (bin.type == "outdoor") "🗑 Luar Ruangan" else "🏠 Dalam Ruangan"

        // Badge belum dikonfigurasi
        holder.tvUnconfigured.visibility = if (!bin.isConfigured) View.VISIBLE else View.GONE

        // Status
        holder.tvStatus.text = bin.status
        holder.tvStatus.setTextColor(statusColor)

        // Nilai sensor
        holder.tvGas.text = "Gas: ${"%.1f".format(bin.gasPpm)} ppm  |  ADC: ${bin.adcValue}"

        // Volume hanya untuk outdoor
        if (bin.type == "outdoor") {
            holder.tvFill.visibility = View.VISIBLE
            val fillColor = when {
                bin.fillPercent >= 85 -> Color.parseColor("#C62828")
                bin.fillPercent >= 60 -> Color.parseColor("#F57F17")
                else                  -> Color.parseColor("#2E7D32")
            }
            holder.tvFill.text = "Volume: ${bin.fillPercent}%  |  Jarak: ${"%.1f".format(bin.distanceCm)} cm"
            holder.tvFill.setTextColor(fillColor)
        } else {
            holder.tvFill.visibility = View.GONE
        }

        // Rekomendasi tindakan
        holder.tvAction.text = when {
            bin.status == "BERBAHAYA" && bin.type == "outdoor" ->
                "→ Segera angkut. Gas & volume kritis."
            bin.status == "BERBAHAYA" ->
                "→ Segera angkut. Kadar gas berbahaya."
            bin.status == "WASPADA" && bin.type == "outdoor" ->
                "→ Jadwalkan pengangkutan segera."
            bin.status == "WASPADA" ->
                "→ Pantau kondisi gas."
            else -> "→ Tidak ada tindakan diperlukan."
        }
        holder.tvAction.setTextColor(statusColor)
    }

    override fun getItemCount() = bins.size

    fun updateData(newBins: List<TrashBin>) {
        bins = newBins
        notifyDataSetChanged()
    }
}

// String dianggap kosong jika blank, "-", atau "null"
private fun String.validOrDefault(default: String): String =
    if (this.isBlank() || this.trim() == "-" || this.trim().lowercase() == "null") default else this