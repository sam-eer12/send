package com.androidmac.companion.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.androidmac.companion.CompanionApplication
import com.androidmac.companion.MainActivity
import com.androidmac.companion.R
import com.androidmac.companion.ServiceConnectionState
import com.androidmac.companion.platform.BatteryMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CompanionConnectionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var backend: CompanionBackend? = null
    private var batteryMonitor: BatteryMonitor? = null
    private var userStopped = false
    private var monitoringCalls = false
    private var wifiBroadcasts: WifiManager.MulticastLock? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallbackRegistered = false
    private val activeLanNetworks = mutableSetOf<Network>()
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(activeLanNetworks) { activeLanNetworks.add(network) }
            backend?.onNetworkChanged()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            backend?.onNetworkChanged()
        }

        override fun onLost(network: Network) {
            val empty = synchronized(activeLanNetworks) {
                activeLanNetworks.remove(network)
                activeLanNetworks.isEmpty()
            }
            if (empty) {
                backend?.onNetworkLost()
            }
        }
    }
    private val callReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            backend?.ringing(state == TelephonyManager.EXTRA_STATE_RINGING)
        }
    }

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

        val app = application as CompanionApplication
        val repo = app.stateRepository
        if (backend == null) {
            val wifi = applicationContext.getSystemService(WifiManager::class.java)
            wifiBroadcasts = wifi?.createMulticastLock("companion-discovery")?.apply { acquire() }
            repo.setServiceState(ServiceConnectionState.Discovering, "Looking for Macs on local Wi-Fi")
            val started = CompanionBackend(this, repo, serviceScope) {
                serviceScope.launch {
                    userStopped = true
                    repo.setServiceState(
                        ServiceConnectionState.DisconnectedBySystem,
                        "Could not open the local-network link. Check Wi-Fi and tap Start Link."
                    )
                    stopSelf()
                }
            }
            backend = started
            app.backend = started
            started.start()
            registerLanCallback()
        }

        if (batteryMonitor == null) {
            batteryMonitor = BatteryMonitor(this) { backend?.updateBattery(it) }.also { it.start() }
        }
        if (!monitoringCalls && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED) {
            ContextCompat.registerReceiver(
                this, callReceiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED
            )
            monitoringCalls = true
        }

        return START_STICKY
    }

    override fun onDestroy() {
        val app = application as CompanionApplication
        if (app.backend === backend) app.backend = null
        backend?.close()
        backend = null
        wifiBroadcasts?.let { if (it.isHeld) it.release() }
        wifiBroadcasts = null
        batteryMonitor?.stop()
        batteryMonitor = null
        if (monitoringCalls) unregisterReceiver(callReceiver)
        unregisterLanCallback()
        serviceScope.cancel()
        if (!userStopped) {
            app.stateRepository.setServiceState(
                ServiceConnectionState.DisconnectedBySystem,
                "Background link stopped by Android. Tap Start Link to reconnect."
            )
        }
        super.onDestroy()
    }

    private fun registerLanCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(request, networkCallback)
            connectivityManager = cm
            networkCallbackRegistered = true
        }
    }

    private fun unregisterLanCallback() {
        if (!networkCallbackRegistered) return
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
        connectivityManager = null
        synchronized(activeLanNetworks) { activeLanNetworks.clear() }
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
            .setSmallIcon(R.drawable.ic_stat_kin)
            .setContentTitle(getString(R.string.app_name))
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
