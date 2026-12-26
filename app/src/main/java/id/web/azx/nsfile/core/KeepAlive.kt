package id.web.azx.nsfile.core

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.IBinder
import id.web.azx.nsfile.term.Terminals
import id.web.azx.nsfile.term.Desktop
import kotlinx.coroutines.*
import android.os.Build
import androidx.core.app.ServiceCompat
import id.web.azx.nsfile.term.TermOptions
import id.web.azx.nsfile.core.Job

/** Layanan latar depan agar salin besar, server FTP, dan sesi terminal tidak dimatikan sistem. */
class KeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private val scope = MainScope()
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val manager get() = getSystemService(NotificationManager::class.java)!!

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel("work", "Proses berjalan", NotificationManager.IMPORTANCE_LOW))
        wake = getSystemService(PowerManager::class.java)!!
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nsfile:work").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java)!!
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nsfile:ftp").apply { setReferenceCounted(false) }
        scope.launch {
            Ops.job.collect {
                if (running) manager.notify(1, build(it))
                delay(500) // batasi laju pembaruan notifikasi
            }
        }
    }

    private fun build(job: Job?): Notification {
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, "work")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(job?.title ?: "NS-File masih bekerja")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
        if (job != null) {
            val percent = if (job.total > 0) (job.done * 100 / job.total).toInt().coerceIn(0, 100) else 0
            val cancel = PendingIntent.getService(this, 1,
                Intent(this, KeepAlive::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
            b.setContentText(job.name).setProgress(100, percent, job.total <= 0)
                .addAction(Notification.Action.Builder(null as Icon?, "Batal", cancel).build())
        }
        return b.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) Ops.cancel()
        val anti = TermOptions.antiKill && (Terminals.sessions.value.isNotEmpty() || Desktop.running)
        // specialUse tidak kena batas 6 jam milik dataSync (Android 15).
        val type = if (anti && Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        ServiceCompat.startForeground(this, 1, build(Ops.job.value), type)
        running = true
        // CPU tetap hidup hanya saat ada operasi file atau FTP, bukan untuk terminal yang diam.
        if (moduleBusy || anti || Ops.job.value != null || ftpRunning) wake?.acquire() else wake?.takeIf { it.isHeld }?.release()
        if (moduleBusy || anti || ftpRunning) wifi?.acquire() else wifi?.takeIf { it.isHeld }?.release()
        if (!needed()) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        running = false
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val CANCEL = "id.web.azx.nsfile.CANCEL"
        @Volatile var ftpRunning = false
        @Volatile var moduleBusy = false
        private var running = false

        private fun needed() = moduleBusy || Ops.job.value != null || ftpRunning || Terminals.sessions.value.isNotEmpty() || Desktop.running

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
