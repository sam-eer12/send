package com.androidmac.companion.transport

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.androidmac.companion.protocol.DeviceType
import com.androidmac.companion.protocol.PeerTrustStore
import com.androidmac.companion.protocol.ProtocolConstants
import com.androidmac.companion.protocol.TrustedPeerRecord
import org.json.JSONObject
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.KeyStore
import javax.security.auth.x500.X500Principal

internal object AndroidIdentity {
    @Synchronized
    fun load(deviceId: String): KeyStore.PrivateKeyEntry {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "companion-tls-$deviceId"
        if (!store.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setCertificateSubject(X500Principal("CN=$deviceId"))
                .setKeySize(2048)
                .setDigests(
                    KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512
                )
                .setSignaturePaddings(
                    KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS
                )
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        return requireNotNull(store.getEntry(alias, null) as? KeyStore.PrivateKeyEntry)
    }
}

internal class TrustedPeers(context: Context) : PeerTrustStore {
    private val prefs = context.getSharedPreferences("companion_trusted_peers", Context.MODE_PRIVATE)

    @Synchronized
    override fun get(deviceId: String): TrustedPeerRecord? {
        val raw = prefs.getString(deviceId, null) ?: return null
        return decodeRecord(deviceId, raw)
    }

    @Synchronized
    override fun all(): List<TrustedPeerRecord> {
        return prefs.all.entries.mapNotNull { (deviceId, value) ->
            val raw = value as? String ?: return@mapNotNull null
            decodeRecord(deviceId, raw)
        }
    }

    @Synchronized
    override fun remember(record: TrustedPeerRecord) {
        val obj = JSONObject()
            .put("cert", Base64.encodeToString(record.certificateDer, Base64.NO_WRAP))
            .put("deviceName", record.deviceName)
            .put("deviceType", record.deviceType.name)
            .put("lastTrustedProtocolVersion", record.lastTrustedProtocolVersion)
        if (record.lastAddress != null) obj.put("lastAddress", record.lastAddress)
        if (record.lastPort != null) obj.put("lastPort", record.lastPort)
        if (!prefs.edit().putString(record.deviceId, obj.toString()).commit()) {
            throw IOException("Could not save pairing")
        }
    }

    @Synchronized
    override fun updateEndpoint(
        deviceId: String,
        deviceName: String,
        deviceType: DeviceType,
        protocolVersion: Int,
        address: String?,
        port: Int?
    ) {
        val existing = get(deviceId) ?: return
        val updated = existing.copy(
            deviceName = deviceName,
            deviceType = deviceType,
            lastTrustedProtocolVersion = maxOf(existing.lastTrustedProtocolVersion, protocolVersion),
            lastAddress = address ?: existing.lastAddress,
            lastPort = port ?: existing.lastPort
        )
        if (updated != existing) {
            runCatching { remember(updated) }
        }
    }

    @Synchronized
    override fun forget(deviceId: String) {
        if (!prefs.edit().remove(deviceId).commit()) throw IOException("Could not remove pairing")
    }

    private fun decodeRecord(deviceId: String, raw: String): TrustedPeerRecord? {
        if (raw.trimStart().startsWith("{")) {
            return runCatching {
                val obj = JSONObject(raw)
                val cert = Base64.decode(obj.getString("cert"), Base64.NO_WRAP)
                val typeName = obj.optString("deviceType", DeviceType.LAPTOP.name)
                val deviceType = runCatching { DeviceType.valueOf(typeName) }.getOrDefault(DeviceType.LAPTOP)
                val lastAddress = if (obj.has("lastAddress") && !obj.isNull("lastAddress")) obj.getString("lastAddress") else null
                val lastPort = if (obj.has("lastPort") && !obj.isNull("lastPort")) obj.getInt("lastPort") else null
                TrustedPeerRecord(
                    deviceId = deviceId,
                    certificateDer = cert,
                    deviceName = obj.optString("deviceName", deviceId.take(12)),
                    deviceType = deviceType,
                    lastTrustedProtocolVersion = obj.optInt("lastTrustedProtocolVersion", ProtocolConstants.PROTOCOL_VERSION),
                    lastAddress = lastAddress,
                    lastPort = lastPort
                )
            }.getOrNull()
        }
        // Backwards-compatible fallback for older raw base64 certificate entries.
        val cert = runCatching { Base64.decode(raw, Base64.NO_WRAP) }.getOrNull() ?: return null
        return TrustedPeerRecord(
            deviceId = deviceId,
            certificateDer = cert,
            deviceName = deviceId.take(12),
            deviceType = DeviceType.LAPTOP
        )
    }
}
