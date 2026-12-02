package com.androidmac.companion

import android.app.Application
import android.os.Build
import java.util.UUID

class CompanionApplication : Application() {
    lateinit var stateRepository: CompanionStateRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("companion_identity", MODE_PRIVATE)
        val deviceId = prefs.getString("device_id", null) ?: run {
            val generated = UUID.randomUUID().toString().replace("-", "")
            prefs.edit().putString("device_id", generated).apply()
            generated
        }
        val rawName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android Phone" }
        val sanitizedName = rawName.replace(Regex("""["',;:.!?()\[\]<>]"""), "")
            .take(32)
            .ifBlank { "Android Phone" }

        stateRepository = CompanionStateRepository(
            localDeviceId = deviceId,
            localDeviceName = sanitizedName
        )
    }
}
