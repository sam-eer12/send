package com.androidmac.companion

import android.app.Application
import android.os.Build
import com.androidmac.companion.protocol.PacketCodec
import com.androidmac.companion.service.CompanionBackend
import java.util.UUID

class CompanionApplication : Application() {
    lateinit var stateRepository: CompanionStateRepository
        private set
    @Volatile internal var backend: CompanionBackend? = null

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
            settings = getSharedPreferences("companion_settings", MODE_PRIVATE)
        )
    }
}
