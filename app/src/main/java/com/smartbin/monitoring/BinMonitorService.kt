package com.smartbin.monitoring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.smartbin.monitoring.model.TrashBin
import com.smartbin.monitoring.repository.FirebaseRepository
import com.smartbin.monitoring.repository.ListenerRegistration
import com.smartbin.monitoring.ui.homeowner.HomeContainerActivity

class BinMonitorService : Service() {

    private val repo             = FirebaseRepository()
    private val prevStatusMap    = mutableMapOf<String, String>()
    private val channelIdAlert   = "smart_bin_alerts"
    private val channelIdService = "smart_bin_service"
    private val notifServiceId   = 1001

    // Cooldown: catat waktu terakhir notif dikirim per bin
    // Notif untuk bin yang sama tidak akan muncul lebih dari 1x per COOLDOWN_MS
    private val lastNotifTime    = mutableMapOf<String, Long>()
    private val COOLDOWN_MS      = 60_000L  // 60 detik

    private var binsRegistration: ListenerRegistration? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForeground(notifServiceId, buildServiceNotification())
        startListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY

    override fun onDestroy() {
        // Jangan start ulang service dari sini: di Android 12+ memulai foreground
        // service dari background melempar ForegroundServiceStartNotAllowedException.
        // START_STICKY sudah membuat sistem menghidupkannya kembali bila dimatikan.
        binsRegistration?.remove()
        binsRegistration = null
        super.onDestroy()
    }

    // Android 15+: foreground service tipe dataSync dibatasi ~6 jam/hari.
    // Saat batas tercapai sistem memanggil onTimeout dan service WAJIB berhenti,
    // jika tidak aplikasi akan crash. Service berjalan lagi saat app dibuka.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    // =====================
    // LISTENER FIREBASE
    // =====================
    private fun startListening() {
        val uid = repo.getCurrentUid() ?: run { stopSelf(); return }

        // observeUserBins ikut memantau bin_ids, jadi alat yang baru
        // ditambahkan langsung terpantau tanpa restart service.
        binsRegistration = repo.observeUserBins(uid) { bins ->
            bins.forEach { bin -> handleStatusChange(bin) }

            // Lupakan bin yang sudah dilepas
            prevStatusMap.keys.retainAll(bins.map { it.id }.toSet())

            // Update notif service dengan status paling kritis
            val worst = bins.maxByOrNull { statusWeight(it.status) }
            if (worst != null) updateServiceNotification(worst)
            else updateServiceNotificationText("Belum ada alat terhubung")
        }
    }

    private fun handleStatusChange(bin: TrashBin) {
        val prevStatus = prevStatusMap[bin.id]

        // Hanya proses jika status benar-benar berubah
        if (prevStatus == bin.status) return

        // Riwayat dicatat oleh firmware ESP32 (tetap tercatat walau app tertutup).
        // Service ini hanya mengirim notifikasi. Tidak ada notif saat pertama load.
        if (prevStatus != null) {
            // Kirim notif alert hanya untuk BERBAHAYA atau WASPADA,
            // dan hanya jika sudah melewati cooldown
            if (bin.status == "BERBAHAYA" || bin.status == "WASPADA") {
                val now      = System.currentTimeMillis()
                val lastTime = lastNotifTime[bin.id] ?: 0L
                if (now - lastTime >= COOLDOWN_MS) {
                    sendAlertNotification(bin)
                    lastNotifTime[bin.id] = now
                }
            }
        }

        prevStatusMap[bin.id] = bin.status
    }

    // =====================
    // NOTIFIKASI ALERT
    // =====================
    private fun sendAlertNotification(bin: TrashBin) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !manager.areNotificationsEnabled()) return

        val isBahaya = bin.status == "BERBAHAYA"
        val title    = if (isBahaya) "🚨 Gas Berbahaya Terdeteksi!" else "⚠️ Peringatan: Status Waspada"
        val body     = buildString {
            append("Kadar gas:${"%.1f".format(bin.gasPpm)} ppm\n")
            append("Lokasi: ${bin.location.ifEmpty { "tidak diketahui" }}")
            if (bin.type == "outdoor" && bin.fillPercent > 0)
                append("\nVolume: ${bin.fillPercent}%")
        }

        val intent = Intent(this, HomeContainerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_tab", "home")
        }
        val pendingIntent = PendingIntent.getActivity(
            this, bin.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, channelIdAlert)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVibrate(longArrayOf(0, 500, 200, 500))
            .setLights(if (isBahaya) Color.RED else Color.YELLOW, 1000, 500)
            .setContentIntent(pendingIntent)
            .build()

        // ID notif berbasis hashCode binId agar per-bin dan tidak duplikat
        // Offset 3000 agar tidak bertabrakan dengan ID lain
        manager.notify(3000 + bin.id.hashCode(), notif)
    }

    // =====================
    // NOTIFIKASI SERVICE (persistent)
    // =====================
    private fun buildServiceNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, HomeContainerActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelIdService)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Smart Bin Monitor")
            .setContentText("Memantau status tempat sampah...")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateServiceNotification(bin: TrashBin) {
        updateServiceNotificationText(when (bin.status) {
            "BERBAHAYA" -> "🔴 BERBAHAYA — Gas: ${"%.1f".format(bin.gasPpm)} ppm"
            "WASPADA"   -> "🟡 WASPADA — Gas: ${"%.1f".format(bin.gasPpm)} ppm"
            else        -> "🟢 Semua bin aman"
        })
    }

    private fun updateServiceNotificationText(text: String) {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, HomeContainerActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, channelIdService)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Smart Bin Monitor")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()

        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(notifServiceId, notif)
    }

    private fun statusWeight(status: String) = when (status) {
        "BERBAHAYA" -> 2; "WASPADA" -> 1; else -> 0
    }

    // =====================
    // NOTIFICATION CHANNELS
    // =====================
    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            manager.createNotificationChannel(
                NotificationChannel(
                    channelIdAlert,
                    "Smart Bin Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description          = "Notifikasi bahaya dan peringatan gas"
                    enableVibration(true)
                    vibrationPattern     = longArrayOf(0, 500, 200, 500)
                    enableLights(true)
                    lightColor           = Color.RED
                    setShowBadge(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )

            manager.createNotificationChannel(
                NotificationChannel(
                    channelIdService,
                    "Smart Bin Status",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Status monitoring berjalan di background"
                    setShowBadge(false)
                }
            )
        }
    }
}