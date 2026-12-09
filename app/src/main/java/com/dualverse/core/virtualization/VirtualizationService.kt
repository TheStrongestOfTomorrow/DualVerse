package com.dualverse.core.virtualization

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.dualverse.DualVerseApplication
import com.dualverse.R
import timber.log.Timber

/**
 * Foreground service that keeps the virtualization runtime alive while a
 * container is running. Declared in the manifest with
 * `foregroundServiceType="specialUse"`.
 */
class VirtualizationService : Service() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(FOREGROUND_NOTIFICATION_ID, buildNotification())
        Timber.d("VirtualizationService started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Timber.d("VirtualizationService onStartCommand action=${intent?.action}")
        // Keep the container alive even if the process is reclaimed.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Timber.d("VirtualizationService destroyed")
        super.onDestroy()
    }

    private fun buildNotification() =
        NotificationCompat.Builder(this, DualVerseApplication.CHANNEL_VIRTUALIZATION)
            .setContentTitle(getString(R.string.channel_virtualization))
            .setContentText(getString(R.string.virtualization_notification_text))
            .setSmallIcon(R.drawable.ic_splash)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(DualVerseApplication.CHANNEL_VIRTUALIZATION) == null) {
                manager.createNotificationChannel(
                    android.app.NotificationChannel(
                        DualVerseApplication.CHANNEL_VIRTUALIZATION,
                        getString(R.string.channel_virtualization),
                        android.app.NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = getString(R.string.channel_virtualization_desc)
                    }
                )
            }
        }
    }

    companion object {
        private const val FOREGROUND_NOTIFICATION_ID = 1001
    }
}
