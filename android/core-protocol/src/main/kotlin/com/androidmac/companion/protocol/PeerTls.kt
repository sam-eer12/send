package com.androidmac.companion.protocol

import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager

class PeerCertificateMismatchException(
    val deviceId: String,
    cause: Throwable? = null
) : SSLHandshakeException("Paired device certificate changed for $deviceId") {
    init {
        if (cause != null) initCause(cause)
    }
}

class PeerTls(private val identity: KeyStore.PrivateKeyEntry) {
    private val certificate = identity.certificate as X509Certificate
    val publicKey: ByteArray get() = certificate.publicKey.encoded

    fun handshake(
        socket: Socket,
        client: Boolean,
        deviceId: String,
        pinnedCertificate: ByteArray?
    ): SSLSocket {
        val trust = PeerTrust(deviceId, pinnedCertificate)
        val context = SSLContext.getInstance("TLS")
        context.init(arrayOf(LocalKey()), arrayOf(trust), null)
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
            if (trust.pinMismatchDetected) {
                throw PeerCertificateMismatchException(deviceId, failure)
            }
            throw failure
        }
    }

    private inner class LocalKey : X509KeyManager {
        private fun supports(type: String): Boolean {
            val alg = certificate.publicKey.algorithm
            return when (alg) {
                "RSA" -> type == "RSA" || type == "RSASSA-PSS"
                "EC" -> type == "EC" || type == "EC_EC" || type == "EC_RSA"
                else -> type == alg
            }
        }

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
        @Volatile
        var pinMismatchDetected: Boolean = false
            private set

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = check(chain)

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) = check(chain)

        private fun check(chain: Array<out X509Certificate>) {
            val certificate = chain.singleOrNull() ?: throw CertificateException("Expected one peer certificate")
            if (extractSingleCommonName(certificate) != deviceId) {
                throw CertificateException("Peer certificate does not match the advertised device")
            }
            if (pinnedCertificate != null && !MessageDigest.isEqual(pinnedCertificate, certificate.encoded)) {
                pinMismatchDetected = true
                throw CertificateException("Paired device certificate changed")
            }
        }
    }

    private companion object {
        const val ALIAS = "local"
    }
}

internal fun extractSingleCommonName(certificate: X509Certificate): String? {
    val der = certificate.subjectX500Principal.encoded ?: return null
    val outer = readDerElement(der, 0, der.size) ?: return null
    if (outer.tag != 0x30 || outer.nextOffset != der.size) return null

    val foundNames = mutableListOf<String>()
    var rdnOffset = outer.contentStart
    while (rdnOffset < outer.contentEnd) {
        val rdn = readDerElement(der, rdnOffset, outer.contentEnd) ?: return null
        if (rdn.tag != 0x31) return null
        var avaOffset = rdn.contentStart
        while (avaOffset < rdn.contentEnd) {
            val ava = readDerElement(der, avaOffset, rdn.contentEnd) ?: return null
            if (ava.tag != 0x30) return null
            val oid = readDerElement(der, ava.contentStart, ava.contentEnd) ?: return null
            if (oid.tag != 0x06) return null
            val value = readDerElement(der, oid.nextOffset, ava.contentEnd) ?: return null
            if (value.nextOffset != ava.contentEnd) return null

            if (isCommonNameOid(der, oid.contentStart, oid.contentEnd)) {
                val decoded = decodeAsn1String(der, value) ?: return null
                foundNames.add(decoded)
            }
            avaOffset = ava.nextOffset
        }
        rdnOffset = rdn.nextOffset
    }
    return foundNames.singleOrNull()
}

private data class DerElement(
    val tag: Int,
    val contentStart: Int,
    val contentEnd: Int,
    val nextOffset: Int
)

private fun readDerElement(bytes: ByteArray, start: Int, limit: Int): DerElement? {
    if (start + 2 > limit) return null
    val tag = bytes[start].toInt() and 0xFF
    // High-tag-number form is unsupported for standard X.500 Name primitives.
    if ((tag and 0x1F) == 0x1F) return null
    val lenByte = bytes[start + 1].toInt() and 0xFF
    var offset = start + 2
    val length: Int = if (lenByte < 0x80) {
        lenByte
    } else {
        val numOctets = lenByte and 0x7F
        // Reject indefinite length (0x80) or absurd length octets (> 4).
        if (numOctets == 0 || numOctets > 4 || offset + numOctets > limit) return null
        var acc = 0
        for (i in 0 until numOctets) {
            acc = (acc shl 8) or (bytes[offset + i].toInt() and 0xFF)
        }
        if (acc < 0) return null
        offset += numOctets
        acc
    }
    if (length > limit - offset) return null
    val contentEnd = offset + length
    return DerElement(tag = tag, contentStart = offset, contentEnd = contentEnd, nextOffset = contentEnd)
}

private fun isCommonNameOid(bytes: ByteArray, start: Int, end: Int): Boolean {
    return end - start == 3 &&
        (bytes[start].toInt() and 0xFF) == 0x55 &&
        (bytes[start + 1].toInt() and 0xFF) == 0x04 &&
        (bytes[start + 2].toInt() and 0xFF) == 0x03
}

private fun decodeAsn1String(bytes: ByteArray, element: DerElement): String? {
    val charset: Charset = when (element.tag) {
        0x0C -> Charsets.UTF_8
        0x13, 0x16 -> Charsets.US_ASCII
        0x14 -> Charsets.ISO_8859_1
        0x1E -> Charsets.UTF_16BE
        0x1C -> Charset.forName("UTF-32BE")
        else -> return null
    }
    val slice = ByteBuffer.wrap(bytes, element.contentStart, element.contentEnd - element.contentStart)
    return runCatching {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(slice)
            .toString()
    }.getOrNull()
}
