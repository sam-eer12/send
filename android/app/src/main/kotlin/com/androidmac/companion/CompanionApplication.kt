package com.androidmac.companion

import android.app.Application
import android.os.Build
import com.androidmac.companion.platform.DirectShareShortcuts
import com.androidmac.companion.protocol.PacketCodec
import com.androidmac.companion.service.CompanionBackend
import com.androidmac.companion.transport.TrustedPeers
import com.androidmac.companion.widget.BatteryWidgetProvider
import com.androidmac.companion.widget.WidgetBatteryStore
import java.util.UUID

class CompanionApplication : Application() {
    lateinit var stateRepository: CompanionStateRepository
        private set
    @Volatile internal var backend: CompanionBackend? = null
    @Volatile private var lastShortcutSignature: String? = null

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("companion_identity", MODE_PRIVATE)
        val deviceId = prefs.getString("device_id", null) ?: run {
            val generated = UUID.randomUUID().toString().replace("-", "")
            check(prefs.edit().putString("device_id", generated).commit())
            generated
        }
        val rawName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android Phone" }
        val sanitizedName = PacketCodec.sanitizeDeviceName(rawName, "Android Phone")

        stateRepository = CompanionStateRepository(
            localDeviceId = deviceId,
            localDeviceName = sanitizedName,
            settings = getSharedPreferences("companion_settings", MODE_PRIVATE),
            onStateSynced = { state ->
                val sig = state.peers
                    .filter { it.paired }
                    .joinToString("|") { "${it.deviceId}:${it.deviceName}:${it.connected}" }
                if (sig != lastShortcutSignature) {
                    lastShortcutSignature = sig
                    DirectShareShortcuts.sync(this, state.peers)
                }
                if (WidgetBatteryStore.syncFromState(this, state)) {
                    BatteryWidgetProvider.requestUpdate(this)
                }
            }
        )

        val restored = TrustedPeers(this).all()
        if (restored.isNotEmpty()) {
            stateRepository.restoreTrustedPeers(restored)
        }
    }
}
