package com.mobilefhotos.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

class CastServerService : Service() {
    companion object {
        @Volatile var photoServer: PhotoServer? = null
        @Volatile var controlServer: ControlServer? = null
        @Volatile var udpServer: UdpControlServer? = null

        @Synchronized
        fun getOrCreateServer(context: Context): PhotoServer {
            val appCtx = context.applicationContext
            if (photoServer == null) {
                photoServer = PhotoServer(appCtx, 8080).apply { try { start() } catch (_: Exception) {} }
            }
            if (controlServer == null) {
                controlServer = ControlServer(photoServer!!, 8081).apply { try { start() } catch (_: Exception) {} }
            }
            if (udpServer == null) {
                udpServer = UdpControlServer(photoServer!!, 8082).apply { try { start() } catch (_: Exception) {} }
            }
            return photoServer!!
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getOrCreateServer(applicationContext)
        startForegroundNotif()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mobilefhotos::CastWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "Mobilefhotos::CastWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getOrCreateServer(applicationContext)
        return START_STICKY
    }

    private fun startForegroundNotif() {
        val chId = "cast_server_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(chId, "TV Cast Service", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, chId)
                .setContentTitle("Mobilefhotos TV Active")
                .setContentText("Screen bandh karsho to pan TV par video chalu raheshe")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Mobilefhotos TV Active")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(201, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(201, notif)
        }
    }

    override fun onDestroy() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
