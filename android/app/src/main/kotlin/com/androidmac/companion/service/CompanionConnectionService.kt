package com.androidmac.companion.service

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
import com.androidmac.companion.CompanionApplication
import com.androidmac.companion.MainActivity
import com.androidmac.companion.ServiceConnectionState
import com.androidmac.companion.platform.BatteryMonitor
import com.androidmac.companion.transport.LanDiscoveryClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class CompanionConnectionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var discoveryClient: LanDiscoveryClient? = null
    private var batteryMonitor: BatteryMonitor? = null
    private var userStopped = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            userStopped = true
            val repo = (application as CompanionApplication).stateRepository
            repo.setServiceState(ServiceConnectionState.Stopped, "Local-network link stopped")
            stopSelf()
            return START_NOT_STICKY
        }

        userStopped = false
        startForegroundCompat()

        val repo = (application as CompanionApplication).stateRepository
        val state = repo.state.value
        repo.setServiceState(ServiceConnectionState.Discovering, "Listening on local Wi-Fi (UDP 1716)")

        if (discoveryClient == null) {
            discoveryClient = LanDiscoveryClient(
                localDeviceId = state.localDeviceId,
                localDeviceName = state.localDeviceName
            ) { identity, address ->
                repo.upsertDiscoveredPeer(identity, address)
            }.also { it.start(serviceScope) }
        }

        if (batteryMonitor == null) {
            batteryMonitor = BatteryMonitor(this) { battery ->
                repo.updateBattery(battery)
            }.also { it.start() }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        discoveryClient?.stop()
        discoveryClient = null
        batteryMonitor?.stop()
        batteryMonitor = null
        serviceScope.cancel()
        if (!userStopped) {
            val repo = (application as CompanionApplication).stateRepository
            repo.setServiceState(
                ServiceConnectionState.DisconnectedBySystem,
                "Background link stopped by Android. Tap Start Link to reconnect."
            )
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CompanionConnectionService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Android–Mac Companion")
            .setContentText("Local-network link active")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Local Network Link",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps your Android phone discoverable to your paired Mac over local Wi-Fi."
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "companion_link_channel"
        private const val NOTIFICATION_ID = 1716
        const val ACTION_STOP = "com.androidmac.companion.ACTION_STOP_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, CompanionConnectionService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CompanionConnectionService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
