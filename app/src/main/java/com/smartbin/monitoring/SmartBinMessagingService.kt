package com.smartbin.monitoring

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.smartbin.monitoring.ui.homeowner.HomeContainerActivity
import com.smartbin.monitoring.ui.officer.OfficerActivity

class SmartBinMessagingService : FirebaseMessagingService() {

    // Cooldown FCM: hindari notif duplikat jika FCM dan BinMonitorService
    // kebetulan mengirim notif untuk event yang sama
    private val COOLDOWN_MS  = 60_000L
    private val lastNotifMap = mutableMapOf<String, Long>()

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val title = message.notification?.title ?: message.data["title"] ?: "Smart Bin Alert"
        val body  = message.notification?.body  ?: message.data["body"]  ?: ""
        val role  = message.data["role"]   ?: "homeowner"
        val binId = message.data["bin_id"] ?: "fcm_default"

        // Cek cooldown per binId agar tidak dobel dengan BinMonitorService
        val now      = System.currentTimeMillis()
        val lastTime = lastNotifMap[binId] ?: 0L
        if (now - lastTime < COOLDOWN_MS) return

        lastNotifMap[binId] = now
        showNotification(title, body, role, binId)
    }

    private fun showNotification(title: String, body: String, role: String, binId: String) {
        val channelId = "smart_bin_alerts"
        val manager   = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "Smart Bin Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifikasi status tempat sampah"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }

        val intent = if (role == "officer") {
            Intent(this, OfficerActivity::class.java)
        } else {
            Intent(this, HomeContainerActivity::class.java)
        }.apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this, binId.hashCode(), intent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()

        // Pakai ID tetap berbasis binId — bukan random — agar tidak tumpuk
        // Offset 4000 agar tidak bertabrakan dengan BinMonitorService (3000+)
        manager.notify(4000 + binId.hashCode(), notification)
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val uid = com.google.firebase.auth.FirebaseAuth
            .getInstance().currentUser?.uid ?: return
        com.google.firebase.database.FirebaseDatabase
            .getInstance().reference
            .child("users").child(uid).child("fcm_token")
            .setValue(token)
    }
}