package com.smartbin.monitoring.ui.officer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.smartbin.monitoring.MainActivity
import com.smartbin.monitoring.R
import com.smartbin.monitoring.repository.FirebaseRepository
import com.smartbin.monitoring.model.TrashBin
import com.smartbin.monitoring.repository.ListenerRegistration

class OfficerActivity : AppCompatActivity() {

    private val repo = FirebaseRepository()
    private lateinit var adapter: BinAdapter
    private lateinit var notificationManager: NotificationManager
    private val channelId      = "smart_bin_officer"
    private val prevStatusMap  = mutableMapOf<String, String>()
    private var binsRegistration: ListenerRegistration? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_officer)

        setupNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        // Muat nama petugas dari Firebase
        val uid = repo.getCurrentUid()
        if (uid != null) {
            repo.getUser(uid) { user ->
                runOnUiThread {
                    val name = user?.name?.takeIf { it.isNotEmpty() }
                        ?: com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.email
                        ?: "Petugas"
                    findViewById<TextView>(R.id.tvOfficerName).text = name
                }
            }
        }

        adapter = BinAdapter(emptyList())
        val rv  = findViewById<RecyclerView>(R.id.rvBins)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        // Tampilkan hanya bin outdoor (tempat sampah umum yang dikelola petugas)
        // Callback Firebase berjalan di main thread; dilepas di onDestroy
        binsRegistration = repo.listenToAllBins { bins -> updateOfficerUI(bins) }

        findViewById<Button>(R.id.btnLogout).setOnClickListener {
            binsRegistration?.remove()
            binsRegistration = null
            repo.logout()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }

    override fun onDestroy() {
        binsRegistration?.remove()
        binsRegistration = null
        super.onDestroy()
    }

    private fun updateOfficerUI(bins: List<TrashBin>) {
        // Semua bin sudah outdoor (difilter di repository)
        // Urutkan: BERBAHAYA → WASPADA → AMAN, lalu per fill% desc
        val sorted = bins.sortedWith(
            compareBy<TrashBin> { statusOrder(it.status) }
                .thenByDescending { it.fillPercent }
                .thenByDescending { it.gasPpm }
        )

        adapter.updateData(sorted)

        // Summary card
        val danger = bins.count { it.status == "BERBAHAYA" }
        val warn   = bins.count { it.status == "WASPADA" }
        val safe   = bins.count { it.status == "AMAN" }

        findViewById<TextView>(R.id.tvSummary).text =
            "${bins.size} tempat sampah luar ruangan terdaftar"

        val tvPriority = findViewById<TextView>(R.id.tvPriorityNote)
        tvPriority.text = when {
            danger > 0 -> "🔴 $danger perlu segera diangkut!  🟡 $warn perlu perhatian  🟢 $safe aman"
            warn   > 0 -> "🟡 $warn perlu perhatian  🟢 $safe aman"
            else       -> "🟢 Semua $safe tempat sampah dalam kondisi aman"
        }
        tvPriority.setTextColor(when {
            danger > 0 -> Color.parseColor("#C62828")
            warn   > 0 -> Color.parseColor("#F57F17")
            else       -> Color.parseColor("#2E7D32")
        })

        // Notifikasi jika ada yang baru masuk status BERBAHAYA
        for (bin in bins) {
            val prev = prevStatusMap[bin.id]
            if (prev != null && prev != bin.status && bin.status == "BERBAHAYA") {
                showOfficerNotification(bin)
            }
            prevStatusMap[bin.id] = bin.status
        }
    }

    private fun statusOrder(status: String) = when (status) {
        "BERBAHAYA" -> 0
        "WASPADA"   -> 1
        else        -> 2
    }

    private fun setupNotificationChannel() {
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Smart Bin Officer Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifikasi status bin untuk petugas"
                enableVibration(true)
                enableLights(true)
                lightColor = Color.RED
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun showOfficerNotification(bin: TrashBin) {
        val gasPpm = "%.1f".format(bin.gasPpm)
        val body   = buildString {
            append("${bin.ownerName} — ${bin.location}\n")
            append("Gas: $gasPpm ppm")
            if (bin.type == "outdoor") append(" | Volume: ${bin.fillPercent}%")
        }

        val notification = androidx.core.app.NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("🚨 ${bin.ownerName} perlu diangkut!")
            .setContentText(body)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setVibrate(longArrayOf(0, 500, 200, 500))
            .build()

        notificationManager.notify(bin.id.hashCode(), notification)
    }
}