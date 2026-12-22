package com.awg31.proxy.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.awg31.proxy.MainActivity
import com.awg31.proxy.model.AwgConfig

class LocalProxyService : Service() {

    private var engine: AwgTunnelEngine = LocalHttpProxyEngine()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val rawConfig = intent.getStringExtra(EXTRA_CONFIG) ?: return START_NOT_STICKY
                val port = intent.getIntExtra(EXTRA_PORT, DEFAULT_PORT)
                val proxyType = intent.getStringExtra(EXTRA_PROXY_TYPE) ?: PROXY_TYPE_HTTP
                val config = AwgConfig.parse(rawConfig)
                engine = if (proxyType == PROXY_TYPE_SOCKS5) {
                    LocalSocks5ProxyEngine()
                } else {
                    LocalHttpProxyEngine()
                }

                createNotificationChannel()
                val notification = buildNotification("$proxyType прокси запущен: 127.0.0.1:$port (${config.detectProtocolVersion()})")
                startForeground(NOTIFICATION_ID, notification)

                try {
                    engine.start(config, port) { msg ->
                        broadcastLog(msg)
                    }
                    isServiceRunning = true
                    currentPort = port
                    broadcastState(true, port)
                } catch (e: Exception) {
                    broadcastLog("Ошибка запуска прокси: ${e.message}")
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                stopProxy()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopProxy()
        super.onDestroy()
    }

    private fun stopProxy() {
        engine.stop()
        isServiceRunning = false
        broadcastLog("Локальный прокси остановлен")
        broadcastState(false, currentPort)
    }

    private fun broadcastLog(message: String) {
        sendBroadcast(Intent(ACTION_LOG).apply {
            setPackage(packageName)
            putExtra(EXTRA_MESSAGE, message)
        })
    }

    private fun broadcastState(running: Boolean, port: Int) {
        sendBroadcast(Intent(ACTION_STATE).apply {
            setPackage(packageName)
            putExtra(EXTRA_RUNNING, running)
            putExtra(EXTRA_PORT, port)
        })
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AWG 3.1 Proxy Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("бурдилетс")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.awg31.proxy.START"
        const val ACTION_STOP = "com.awg31.proxy.STOP"
        const val ACTION_LOG = "com.awg31.proxy.LOG"
        const val ACTION_STATE = "com.awg31.proxy.STATE"

        const val EXTRA_CONFIG = "extra_config"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_MESSAGE = "extra_message"
        const val EXTRA_RUNNING = "extra_running"
        const val EXTRA_PROXY_TYPE = "extra_proxy_type"
        const val PROXY_TYPE_HTTP = "HTTP"
        const val PROXY_TYPE_SOCKS5 = "SOCKS5"

        const val DEFAULT_PORT = 10808
        private const val CHANNEL_ID = "awg31_proxy_channel"
        private const val NOTIFICATION_ID = 3101

        @Volatile
        var isServiceRunning: Boolean = false

        @Volatile
        var currentPort: Int = DEFAULT_PORT
    }
}
