package com.example.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import java.io.File
import java.net.InetAddress

/**
 * Foreground service (`mediaPlayback`) that owns the embedded authenticated HTTP Range server
 * so casting continues uninterrupted when the screen turns off or the app is backgrounded.
 */
class CastMediaForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                onStopRequestedByNotification?.invoke()
                stopServerAndSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val device = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "TV"
                val title = intent.getStringExtra(EXTRA_MEDIA_TITLE) ?: "Casting media"
                promoteToForeground(buildNotification(device, title))
                return START_STICKY
            }
            else -> {
                val device = intent?.getStringExtra(EXTRA_DEVICE_NAME) ?: "TV"
                val title = intent?.getStringExtra(EXTRA_MEDIA_TITLE) ?: "Ready to cast"
                promoteToForeground(buildNotification(device, title))
                ensureServerStarted()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Keep cleanup strictly self-contained when the OS or Stop action terminates the service.
        activeServer?.stop()
        activeServer = null
        cleanupConvertedCache(cacheDir)
    }

    private fun promoteToForeground(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun buildNotification(deviceName: String, mediaTitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, CastMediaForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Casting to $deviceName")
            .setContentText(mediaTitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Cast to TV",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps local HTTP streaming active while casting to a TV."
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun stopServerAndSelf() {
        activeServer?.stop()
        activeServer = null
        cleanupConvertedCache(cacheDir)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "televault_cast"
        private const val NOTIFICATION_ID = 4407
        private const val ACTION_START = "com.example.cast.ACTION_START"
        private const val ACTION_UPDATE = "com.example.cast.ACTION_UPDATE"
        private const val ACTION_STOP = "com.example.cast.ACTION_STOP"
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val EXTRA_MEDIA_TITLE = "media_title"

        @Volatile
        private var activeServer: LocalCastMediaServer? = null

        @Volatile
        var onStopRequestedByNotification: (() -> Unit)? = null

        fun ensureServerStarted(): LocalCastMediaServer {
            activeServer?.let { server ->
                if (server.isRunning) return server
            }
            synchronized(this) {
                activeServer?.let { server ->
                    if (server.isRunning) return server
                }
                // Bind on all interfaces so TVs on the same LAN/VLAN can always reach the ephemeral port.
                val server = LocalCastMediaServer(bindAddress = InetAddress.getByName("0.0.0.0"))
                server.start()
                activeServer = server
                return server
            }
        }

        fun startOrUpdate(context: Context, deviceName: String, mediaTitle: String) {
            ensureServerStarted()
            val intent = Intent(context, CastMediaForegroundService::class.java).apply {
                action = if (activeServer?.isRunning == true) ACTION_UPDATE else ACTION_START
                putExtra(EXTRA_DEVICE_NAME, deviceName)
                putExtra(EXTRA_MEDIA_TITLE, mediaTitle)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            activeServer?.stop()
            activeServer = null
            cleanupConvertedCache(context.cacheDir)
            runCatching {
                context.stopService(Intent(context, CastMediaForegroundService::class.java))
            }
        }

        fun cleanupConvertedCache(cacheDir: File) {
            runCatching {
                val dir = File(cacheDir, "cast_converted")
                if (dir.exists()) {
                    dir.listFiles()?.forEach { it.delete() }
                }
            }
        }
    }
}
