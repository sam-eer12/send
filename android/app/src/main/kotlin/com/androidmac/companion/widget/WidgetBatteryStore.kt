package com.androidmac.companion.widget

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.androidmac.companion.CompanionUiState

data class WidgetBatterySnapshot(
    val phoneName: String,
    val phoneCharge: Int?,
    val phoneCharging: Boolean,
    val macDeviceId: String?,
    val macName: String?,
    val macCharge: Int?,
    val macCharging: Boolean,
    val macConnected: Boolean,
    val macUpdatedAtMs: Long
)

object WidgetBatteryStore {
    private const val PREFS_NAME = "kin_battery_widget"
    private const val KEY_PHONE_NAME = "phone_name"
    private const val KEY_PHONE_CHARGE = "phone_charge"
    private const val KEY_PHONE_CHARGING = "phone_charging"
    private const val KEY_MAC_ID = "mac_id"
    private const val KEY_MAC_NAME = "mac_name"
    private const val KEY_MAC_CHARGE = "mac_charge"
    private const val KEY_MAC_CHARGING = "mac_charging"
    private const val KEY_MAC_CONNECTED = "mac_connected"
    private const val KEY_MAC_UPDATED_MS = "mac_updated_ms"

    fun load(context: Context): WidgetBatterySnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val livePhone = readLivePhoneBattery(context)
        val storedPhoneCharge = prefs.getInt(KEY_PHONE_CHARGE, -1).takeIf { it in 0..100 }
        val storedPhoneCharging = prefs.getBoolean(KEY_PHONE_CHARGING, false)

        return WidgetBatterySnapshot(
            phoneName = prefs.getString(KEY_PHONE_NAME, null) ?: android.os.Build.MODEL.ifEmpty { "Phone" },
            phoneCharge = livePhone?.first ?: storedPhoneCharge,
            phoneCharging = livePhone?.second ?: storedPhoneCharging,
            macDeviceId = prefs.getString(KEY_MAC_ID, null),
            macName = prefs.getString(KEY_MAC_NAME, null),
            macCharge = prefs.getInt(KEY_MAC_CHARGE, -1).takeIf { it in 0..100 },
            macCharging = prefs.getBoolean(KEY_MAC_CHARGING, false),
            macConnected = prefs.getBoolean(KEY_MAC_CONNECTED, false),
            macUpdatedAtMs = prefs.getLong(KEY_MAC_UPDATED_MS, 0L)
        )
    }

    fun syncFromState(context: Context, state: CompanionUiState): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prev = load(context)

        val pairedPeers = state.peers.filter { it.paired }
        val selectedPeer = state.selectedPeerId?.let { id -> pairedPeers.find { it.deviceId == id } }
        val primaryMac = selectedPeer
            ?: pairedPeers.firstOrNull { it.connected && it.batteryCharge != null }
            ?: pairedPeers.firstOrNull { it.connected }
            ?: pairedPeers.firstOrNull()

        val phoneCharge = state.battery.currentCharge.takeIf { it in 0..100 } ?: prev.phoneCharge
        val phoneCharging = if (state.battery.currentCharge >= 0) state.battery.isCharging else prev.phoneCharging

        val macCharge = when {
            primaryMac == null -> null
            primaryMac.batteryCharge != null -> primaryMac.batteryCharge
            primaryMac.deviceId == prev.macDeviceId -> prev.macCharge
            else -> null
        }
        val macCharging = when {
            primaryMac == null -> false
            primaryMac.batteryCharge != null -> primaryMac.batteryCharging
            primaryMac.deviceId == prev.macDeviceId -> prev.macCharging
            else -> false
        }
        val macUpdatedAt = when {
            primaryMac == null -> 0L
            primaryMac.batteryUpdatedAtMs > 0L -> primaryMac.batteryUpdatedAtMs
            primaryMac.deviceId == prev.macDeviceId -> prev.macUpdatedAtMs
            else -> 0L
        }

        val next = WidgetBatterySnapshot(
            phoneName = state.localDeviceName,
            phoneCharge = phoneCharge,
            phoneCharging = phoneCharging,
            macDeviceId = primaryMac?.deviceId,
            macName = primaryMac?.deviceName,
            macCharge = macCharge,
            macCharging = macCharging,
            macConnected = primaryMac?.connected == true,
            macUpdatedAtMs = macUpdatedAt
        )

        if (next == prev) return false

        prefs.edit()
            .putString(KEY_PHONE_NAME, next.phoneName)
            .putInt(KEY_PHONE_CHARGE, next.phoneCharge ?: -1)
            .putBoolean(KEY_PHONE_CHARGING, next.phoneCharging)
            .putString(KEY_MAC_ID, next.macDeviceId)
            .putString(KEY_MAC_NAME, next.macName)
            .putInt(KEY_MAC_CHARGE, next.macCharge ?: -1)
            .putBoolean(KEY_MAC_CHARGING, next.macCharging)
            .putBoolean(KEY_MAC_CONNECTED, next.macConnected)
            .putLong(KEY_MAC_UPDATED_MS, next.macUpdatedAtMs)
            .apply()
        return true
    }

    private fun readLivePhoneBattery(context: Context): Pair<Int, Boolean>? {
        val sticky = runCatching {
            context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return null
        val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (level < 0 || scale <= 0) return null
        val pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }
}
