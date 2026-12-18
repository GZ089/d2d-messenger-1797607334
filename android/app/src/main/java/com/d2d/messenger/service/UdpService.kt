package com.d2d.messenger.service

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class UdpService : Service() {
    companion object { const val CHANNEL_ID = "d2d_udp_service"; const val NOTIF_ID = 1001 }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "D2D Network", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("D2D Messenger")
            .setContentText("Maintaining UDP peer connection")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true).build()
        startForeground(NOTIF_ID, n)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
}
