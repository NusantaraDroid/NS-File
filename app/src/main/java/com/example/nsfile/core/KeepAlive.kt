package com.example.nsfile.core

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.example.nsfile.term.Terminals

/** Layanan latar depan agar salin besar, server FTP, dan sesi terminal tidak dimatikan sistem. */
class KeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("work", "Proses berjalan", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "work")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("NS-File masih bekerja")
            .setContentIntent(open)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        running = true
        if (!needed()) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        @Volatile var ftpRunning = false
        private var running = false

        private fun needed() = Ops.job.value != null || ftpRunning || Terminals.sessions.value.isNotEmpty()

        fun update() {
            val intent = Intent(Engine.app, KeepAlive::class.java)
            runCatching {
                // Menghentikan layanan yang belum memanggil startForeground akan membuat aplikasi crash;
                // kalau belum jalan, ia berhenti sendiri di onStartCommand.
                if (needed()) Engine.app.startForegroundService(intent)
                else if (running) Engine.app.stopService(intent)
            }
        }
    }
}
