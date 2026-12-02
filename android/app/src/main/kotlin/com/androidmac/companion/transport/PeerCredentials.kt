package com.androidmac.companion.transport

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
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

internal class TrustedPeers(context: Context) {
    private val prefs = context.getSharedPreferences("companion_trusted_peers", Context.MODE_PRIVATE)

    fun certificate(deviceId: String): ByteArray? =
        prefs.getString(deviceId, null)?.let { Base64.decode(it, Base64.NO_WRAP) }

    fun remember(deviceId: String, certificate: ByteArray) {
        val encoded = Base64.encodeToString(certificate, Base64.NO_WRAP)
        if (!prefs.edit().putString(deviceId, encoded).commit()) throw IOException("Could not save pairing")
    }

    fun forget(deviceId: String) {
        if (!prefs.edit().remove(deviceId).commit()) throw IOException("Could not remove pairing")
    }
}
