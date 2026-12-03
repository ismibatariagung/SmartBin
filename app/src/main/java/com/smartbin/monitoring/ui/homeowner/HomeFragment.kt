package com.smartbin.monitoring.ui.homeowner

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.fragment.app.Fragment
import com.smartbin.monitoring.R
import com.smartbin.monitoring.model.TrashBin
import com.smartbin.monitoring.repository.FirebaseRepository
import com.smartbin.monitoring.repository.ListenerRegistration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeFragment : Fragment() {

    private val repo = FirebaseRepository()
    private lateinit var containerBins     : LinearLayout
    private lateinit var layoutNoDevice    : View
    private lateinit var tvConnectionStatus: TextView
    private var binsRegistration: ListenerRegistration? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_home, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        containerBins      = view.findViewById(R.id.containerBins)
        layoutNoDevice     = view.findViewById(R.id.layoutNoDevice)
        tvConnectionStatus = view.findViewById(R.id.tvConnectionStatus)

        val uid = repo.getCurrentUid() ?: return

        // Callback Firebase berjalan di main thread; listener dilepas di onDestroyView
        binsRegistration = repo.observeUserBins(uid) { bins -> renderBinCards(bins) }
    }

    override fun onDestroyView() {
        binsRegistration?.remove()
        binsRegistration = null
        super.onDestroyView()
    }

    private fun showNoBinUI() {
        layoutNoDevice.visibility = View.VISIBLE
        containerBins.visibility  = View.GONE
    }

    private fun renderBinCards(bins: List<TrashBin>) {
        if (bins.isEmpty()) { showNoBinUI(); return }

        layoutNoDevice.visibility = View.GONE
        containerBins.visibility  = View.VISIBLE
        containerBins.removeAllViews()

        // Update connection status chip
        val worstBin = bins.minByOrNull { statusOrder(it.status) }
        val timeDiff = System.currentTimeMillis() / 1000 - (worstBin?.lastUpdated ?: 0)
        val isValid  = (worstBin?.lastUpdated ?: 0) > 1_000_000_000L
        val isRecent = if (isValid) timeDiff < 60 else true
        tvConnectionStatus.text = if (isRecent) "\u25CF Realtime aktif" else "\u25CF Koneksi terputus"
        tvConnectionStatus.setTextColor(
            if (isRecent) Color.parseColor("#FFFFFF") else Color.parseColor("#FFCDD2")
        )

        // Pisahkan berdasarkan tipe, ambil yang statusnya paling buruk per tipe
        val indoorBins  = bins.filter { it.type != "outdoor" }
        val outdoorBins = bins.filter { it.type == "outdoor" }

        val representativeIndoor  = indoorBins.minByOrNull  { statusOrder(it.status) }
        val representativeOutdoor = outdoorBins.minByOrNull { statusOrder(it.status) }

        // Tampilkan card indoor dulu, lalu outdoor
        representativeIndoor?.let  { bin ->
            val card = layoutInflater.inflate(R.layout.card_bin_monitor, containerBins, false)
            bindBinCard(card, bin, isOutdoor = false, deviceCount = indoorBins.size)
            containerBins.addView(card)
        }

        representativeOutdoor?.let { bin ->
            val card = layoutInflater.inflate(R.layout.card_bin_monitor, containerBins, false)
            bindBinCard(card, bin, isOutdoor = true, deviceCount = outdoorBins.size)
            containerBins.addView(card)
        }
    }

    private fun bindBinCard(card: View, bin: TrashBin, isOutdoor: Boolean, deviceCount: Int) {

        // Badge tipe
        val tvTypeBadge = card.findViewById<TextView>(R.id.tvTypeBadge)
        tvTypeBadge.text = if (isOutdoor) "OUTDOOR" else "INDOOR"
        tvTypeBadge.setBackgroundColor(
            if (isOutdoor) Color.parseColor("#1565C0") else Color.parseColor("#2E7D32")
        )

        // Label jumlah alat (jika lebih dari 1)
        val tvDeviceCount = card.findViewById<TextView>(R.id.tvDeviceCount)
        if (deviceCount > 1) {
            tvDeviceCount.visibility = View.VISIBLE
            tvDeviceCount.text = "$deviceCount alat • menampilkan terburuk"
        } else {
            tvDeviceCount.visibility = View.GONE
        }

        // Status
        val tvStatus = card.findViewById<TextView>(R.id.tvStatus)
        tvStatus.text = bin.status
        tvStatus.setBackgroundColor(when (bin.status) {
            "BERBAHAYA" -> Color.parseColor("#C62828")
            "WASPADA"   -> Color.parseColor("#F57F17")
            else        -> Color.parseColor("#2E7D32")
        })

        // Gas
        card.findViewById<TextView>(R.id.tvGas).text = "%.1f ppm".format(bin.gasPpm)
        val gasPercent = ((bin.gasPpm / 10.0) * 100).toInt().coerceIn(0, 100)
        card.findViewById<ProgressBar>(R.id.progressGas).progress = gasPercent

        // ADC
        val tvAdc = card.findViewById<TextView>(R.id.tvAdc)
        tvAdc.text = "${bin.adcValue}"
        tvAdc.setTextColor(when {
            bin.adcValue >= 1600 -> Color.parseColor("#C62828")
            bin.adcValue >= 1500 -> Color.parseColor("#F57F17")
            else                 -> Color.parseColor("#1B5E20")
        })

        // Volume — hanya outdoor
        val cardVolume = card.findViewById<CardView>(R.id.cardVolume)
        if (isOutdoor) {
            cardVolume.visibility = View.VISIBLE
            card.findViewById<TextView>(R.id.tvFillPercent).text = "${bin.fillPercent}%"
            card.findViewById<ProgressBar>(R.id.progressFill).progress = bin.fillPercent
            card.findViewById<TextView>(R.id.tvFillPercent).setTextColor(when {
                bin.fillPercent >= 85 -> Color.parseColor("#C62828")
                bin.fillPercent >= 60 -> Color.parseColor("#F57F17")
                else                  -> Color.parseColor("#1B5E20")
            })
            val distText = if (bin.distanceCm > 0) "%.1f cm".format(bin.distanceCm) else "- cm"
            card.findViewById<TextView>(R.id.tvDistance).text = distText
        } else {
            cardVolume.visibility = View.GONE
        }

        // Rekomendasi
        card.findViewById<TextView>(R.id.tvRecommendation).text = when {
            bin.status == "BERBAHAYA" && isOutdoor ->
                "Gas dan/atau volume kritis! Segera angkut sampah dan hindari area sekitar tempat sampah."
            bin.status == "BERBAHAYA" ->
                "Gas berbahaya terdeteksi! Segera pindahkan sampah ke luar dan buka ventilasi."
            bin.status == "WASPADA" && isOutdoor ->
                "Gas meningkat atau sampah hampir penuh. Pertimbangkan untuk segera mengangkut."
            bin.status == "WASPADA" ->
                "Kadar gas meningkat. Pertimbangkan memindahkan sampah ke luar."
            isOutdoor ->
                "Kondisi aman. Volume dan kadar gas dalam batas normal."
            else ->
                "Kondisi aman. Tidak ada tindakan yang diperlukan."
        }

        // Timestamp
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        card.findViewById<TextView>(R.id.tvLastUpdated).text =
            "Terakhir diperbarui: ${sdf.format(Date(bin.lastUpdated * 1000))}"
    }

    private fun statusOrder(status: String) = when (status) {
        "BERBAHAYA" -> 0
        "WASPADA"   -> 1
        else        -> 2
    }
}