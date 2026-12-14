package com.obrolin.engine

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.obrolin.ObrolinApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service selama ada jawaban yang sedang ditulis, agar Android tidak mematikan proses
 * saat app ditinggal. Service tidak menjalankan streaming sendiri (itu di ChatEngine); ia hanya
 * menjaga proses tetap hidup dan berhenti sendiri ketika tidak ada stream lagi.
 */
class StreamService : Service() {

    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val c = (application as ObrolinApp).container
        c.notifier.ensureChannels()
        try {
            ServiceCompat.startForeground(
                this, Notifier.ID_STREAM, c.notifier.streamingNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            )
        } catch (e: Exception) {
            // Mis. dibatasi sistem: streaming tetap jalan selama app terbuka.
            stopSelf()
            return START_NOT_STICKY
        }
        if (watcher?.isActive != true) {
            watcher = c.appScope.launch {
                while (true) {
                    c.engine.streams.first { it.isEmpty() }
                    delay(1_500) // jeda kecil: mungkin ada stream baru (mis. Bandingkan)
                    if (c.engine.streams.value.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            ServiceCompat.stopForeground(this@StreamService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                        break
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watcher?.cancel()
        watcher = null
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, StreamService::class.java))
            } catch (e: Exception) {
                // Tidak boleh memulai dari latar belakang: abaikan, stream tetap jalan.
            }
        }
    }
}
