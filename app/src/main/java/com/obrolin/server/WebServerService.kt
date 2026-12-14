package com.obrolin.server

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.obrolin.ObrolinApp
import com.obrolin.R
import com.obrolin.engine.Notifier
import com.obrolin.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Menjaga server web tetap hidup saat layar mati: foreground service + wake lock + Wi-Fi lock.
 * Mati sendiri setelah tidak ada akses selama "autoStopMin" menit.
 */
class WebServerService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var idleJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val c = (application as ObrolinApp).container
        if (intent?.action == ACTION_STOP) {
            stopEverything()
            return START_NOT_STICKY
        }
        c.notifier.ensureChannels()
        try {
            ServiceCompat.startForeground(
                this, ID, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            )
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!c.web.running.value && !c.web.start()) {
            stopEverything()
            return START_NOT_STICKY
        }
        acquireLocks()
        if (idleJob?.isActive != true) {
            idleJob = c.appScope.launch {
                while (true) {
                    delay(60_000)
                    val limit = c.web.access.autoStopMin
                    if (limit > 0 && System.currentTimeMillis() - c.web.lastActivity > limit * 60_000L) {
                        stopFromBackground()
                        break
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun notification() = NotificationCompat.Builder(this, Notifier.CH_STREAM)
        .setSmallIcon(R.drawable.ic_stat_chat)
        .setContentTitle("Akses perangkat lain aktif")
        .setContentText("Obrolin bisa dibuka dari iPhone/perangkat lain di jaringan yang sama atau Tailscale.")
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .addAction(
            0, "Matikan",
            PendingIntent.getService(
                this, 2, Intent(this, WebServerService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Obrolin:WebServer").apply { setReferenceCounted(false); acquire() }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "Obrolin:WebServer").apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun stopFromBackground() {
        android.os.Handler(mainLooper).post { stopEverything() }
    }

    private fun stopEverything() {
        (application as ObrolinApp).container.web.stop()
        releaseLocks()
        idleJob?.cancel()
        idleJob = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        (application as ObrolinApp).container.web.stop()
        releaseLocks()
        idleJob?.cancel()
        super.onDestroy()
    }

    companion object {
        const val ID = 1101
        const val ACTION_STOP = "com.obrolin.web.STOP"

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, WebServerService::class.java))
            } catch (e: Exception) {
                // Tidak boleh memulai dari latar belakang.
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.startService(Intent(ctx, WebServerService::class.java).setAction(ACTION_STOP))
            } catch (e: Exception) {
                (ctx.applicationContext as ObrolinApp).container.web.stop()
            }
        }
    }
}
