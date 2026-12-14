package com.obrolin.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.obrolin.R
import com.obrolin.ui.MainActivity

/** Notifikasi: jawaban sedang ditulis (foreground service), jawaban selesai, saldo habis. */
class Notifier(private val ctx: Context) {

    companion object {
        const val CH_STREAM = "stream"
        const val CH_EVENTS = "events"
        const val ID_STREAM = 1001
        const val ID_DONE = 1002
        const val ID_BALANCE = 1003
    }

    fun ensureChannels() {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_STREAM, "Sedang menulis jawaban", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Tampil selama AI menulis, agar jawaban tidak terputus saat app ditinggal."
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_EVENTS, "Pemberitahuan", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Jawaban selesai dan saldo habis."
            }
        )
    }

    fun canPost(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(): PendingIntent =
        PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    fun streamingNotification(): Notification =
        NotificationCompat.Builder(ctx, CH_STREAM)
            .setSmallIcon(R.drawable.ic_stat_chat)
            .setContentTitle("Obrolin sedang menulis jawaban")
            .setContentText("Kamu bisa meninggalkan app; jawaban tetap dilanjutkan.")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .build()

    fun done(title: String) = post(
        ID_DONE,
        NotificationCompat.Builder(ctx, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_chat)
            .setContentTitle("Jawaban selesai")
            .setContentText(title)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
    )

    fun balance(provider: String) = post(
        ID_BALANCE,
        NotificationCompat.Builder(ctx, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_chat)
            .setContentTitle("Saldo $provider habis")
            .setContentText("Topup di Console penyedia agar bisa chat lagi.")
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
    )

    @SuppressLint("MissingPermission")
    private fun post(id: Int, n: Notification) {
        if (!canPost()) return
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (e: SecurityException) {
            // Izin dicabut di tengah jalan: abaikan.
        }
    }
}
