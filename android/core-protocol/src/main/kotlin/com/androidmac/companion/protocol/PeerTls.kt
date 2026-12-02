package com.androidmac.companion.protocol

import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

class PeerTls(private val identity: KeyStore.PrivateKeyEntry) {
    private val certificate = identity.certificate as X509Certificate
    val publicKey: ByteArray get() = certificate.publicKey.encoded

    fun handshake(
        socket: Socket,
        client: Boolean,
        deviceId: String,
        pinnedCertificate: ByteArray?
    ): SSLSocket {
        val context = SSLContext.getInstance("TLS")
        context.init(arrayOf(LocalKey()), arrayOf(PeerTrust(deviceId, pinnedCertificate)), null)
        val tls = context.socketFactory.createSocket(
            socket, socket.inetAddress.hostAddress, socket.port, true
        ) as SSLSocket
        try {
            tls.useClientMode = client
            tls.enabledProtocols = tls.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
                .toTypedArray()
            if (!client) tls.needClientAuth = true
            tls.startHandshake()
            return tls
        } catch (failure: Exception) {
            runCatching { tls.close() }
            throw failure
        }
    }

    private inner class LocalKey : X509KeyManager {
        private fun supports(type: String): Boolean =
            type == certificate.publicKey.algorithm || (type == "RSASSA-PSS" && certificate.publicKey.algorithm == "RSA")

        override fun getClientAliases(keyType: String, issuers: Array<out Principal>?) =
            if (supports(keyType)) arrayOf(ALIAS) else null

        override fun chooseClientAlias(
            keyTypes: Array<out String>, issuers: Array<out Principal>?, socket: Socket?
        ): String? = ALIAS.takeIf { keyTypes.any(::supports) }

        override fun getServerAliases(keyType: String, issuers: Array<out Principal>?) =
            getClientAliases(keyType, issuers)

        override fun chooseServerAlias(keyType: String, issuers: Array<out Principal>?, socket: Socket?) =
            ALIAS.takeIf { supports(keyType) }

        override fun getCertificateChain(alias: String): Array<X509Certificate>? =
            if (alias == ALIAS) arrayOf(certificate) else null

        override fun getPrivateKey(alias: String): PrivateKey? =
            identity.privateKey.takeIf { alias == ALIAS }
    }

    private class PeerTrust(
        private val deviceId: String,
        private val pinnedCertificate: ByteArray?
    ) : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = check(chain)

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) = check(chain)

        private fun check(chain: Array<out X509Certificate>) {
            val certificate = chain.singleOrNull() ?: throw CertificateException("Expected one peer certificate")
            if (certificate.subjectX500Principal.getName(X500Principal.RFC2253) != "CN=$deviceId") {
                throw CertificateException("Peer certificate does not match the advertised device")
            }
            if (pinnedCertificate != null && !MessageDigest.isEqual(pinnedCertificate, certificate.encoded)) {
                throw CertificateException("Paired device certificate changed")
            }
        }
    }

    private companion object {
        const val ALIAS = "local"
    }
}
