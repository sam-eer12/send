package com.androidmac.companion.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class ControlHandshakeTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun exchangesTargetedIdentityAndBatteryOnMutuallyAuthenticatedTls() {
        val phoneKey = identityKey(phone.deviceId)
        val macKey = identityKey(mac.deviceId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val acceptor = executor.submit {
                    listener.accept().use { raw ->
                        raw.soTimeout = 5_000
                        val announced = ControlHandshake.readDialIdentity(raw.getInputStream(), mac)
                        assertEquals(phone.deviceId, announced.deviceId)
                        PeerTls(macKey).handshake(raw, true, phone.deviceId, phoneKey.certificate.encoded).use { tls ->
                            val input = tls.getInputStream().buffered()
                            val authenticated = ControlHandshake.exchangeIdentity(input, tls.getOutputStream(), mac, announced)
                            assertEquals(phone, authenticated)
                            val packet = requireNotNull(input.readPacket())
                            assertEquals(BatteryBody(76, true), PacketCodec.decodeBody<BatteryBody>(packet))
                        }
                    }
                }

                Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { raw ->
                    raw.soTimeout = 5_000
                    ControlHandshake.writeDialIdentity(raw.getOutputStream(), phone, mac)
                    PeerTls(phoneKey).handshake(raw, false, mac.deviceId, macKey.certificate.encoded).use { tls ->
                        val authenticated = ControlHandshake.exchangeIdentity(tls.getInputStream(), tls.getOutputStream(), phone, mac)
                        assertEquals(mac, authenticated)
                        tls.getOutputStream().writePacket(
                            PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_BATTERY, BatteryBody(76, true))
                        )
                    }
                }
                acceptor.get(10, TimeUnit.SECONDS)
            }

            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val acceptor = executor.submit {
                    listener.accept().use { raw ->
                        raw.soTimeout = 5_000
                        assertThrows(PeerCertificateMismatchException::class.java) {
                            PeerTls(macKey).handshake(raw, true, phone.deviceId, macKey.certificate.encoded)
                        }
                    }
                }
                Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { raw ->
                    raw.soTimeout = 5_000
                    try {
                        PeerTls(phoneKey).handshake(raw, false, mac.deviceId, null).close()
                    } catch (_: IOException) {
                        // The verifier may close before the server completes its half.
                    }
                }
                acceptor.get(10, TimeUnit.SECONDS)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun extractsCommonNameAcrossMultiRdnAndEcCertificates() {
        val singleCn = identityKey(phone.deviceId, dname = "CN=${phone.deviceId}").certificate as X509Certificate
        assertEquals(phone.deviceId, extractSingleCommonName(singleCn))

        val kdeStyle = identityKey(
            phone.deviceId,
            dname = "CN=${phone.deviceId}, O=KDE, OU=KDE Connect"
        ).certificate as X509Certificate
        assertEquals(phone.deviceId, extractSingleCommonName(kdeStyle))

        val multiCn = identityKey(
            phone.deviceId,
            dname = "CN=${phone.deviceId}, CN=extra"
        ).certificate as X509Certificate
        assertNull(extractSingleCommonName(multiCn))

        val ecPhone = identityKey(phone.deviceId, keyAlg = "EC", keySize = 256, dname = "CN=${phone.deviceId}, O=KDE")
        val ecMac = identityKey(mac.deviceId, keyAlg = "EC", keySize = 256, dname = "CN=${mac.deviceId}, O=KDE")
        val executor = Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val acceptor = executor.submit {
                    listener.accept().use { raw ->
                        raw.soTimeout = 5_000
                        val announced = ControlHandshake.readDialIdentity(raw.getInputStream(), mac)
                        PeerTls(ecMac).handshake(raw, true, phone.deviceId, ecPhone.certificate.encoded).use { tls ->
                            val input = tls.getInputStream().buffered()
                            val authenticated = ControlHandshake.exchangeIdentity(input, tls.getOutputStream(), mac, announced)
                            assertEquals(phone, authenticated)
                        }
                    }
                }
                Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { raw ->
                    raw.soTimeout = 5_000
                    ControlHandshake.writeDialIdentity(raw.getOutputStream(), phone, mac)
                    PeerTls(ecPhone).handshake(raw, false, mac.deviceId, ecMac.certificate.encoded).use { tls ->
                        val authenticated = ControlHandshake.exchangeIdentity(tls.getInputStream(), tls.getOutputStream(), phone, mac)
                        assertEquals(mac, authenticated)
                    }
                }
                acceptor.get(10, TimeUnit.SECONDS)
            }

            // Verify client-side pin mismatch also throws PeerCertificateMismatchException directly.
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val acceptor = executor.submit {
                    listener.accept().use { raw ->
                        raw.soTimeout = 5_000
                        runCatching {
                            PeerTls(ecMac).handshake(raw, false, phone.deviceId, null).close()
                        }
                    }
                }
                Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { raw ->
                    raw.soTimeout = 5_000
                    assertThrows(PeerCertificateMismatchException::class.java) {
                        PeerTls(ecPhone).handshake(raw, true, mac.deviceId, ecPhone.certificate.encoded)
                    }
                }
                acceptor.get(10, TimeUnit.SECONDS)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun decodesStrictDiscoveryDatagramsAndSanitizesDeviceNames() {
        val validLine = PacketCodec.encodeLine(ControlHandshake.packet(phone.copy(tcpPort = 1716)))
        val validBytes = validLine.toByteArray(Charsets.UTF_8)
        assertEquals(1716, PacketCodec.decodeDiscoveryDatagram(validBytes, validBytes.size).tcpPort)

        val noNewline = validLine.trimEnd('\n').toByteArray(Charsets.UTF_8)
        assertEquals(1716, PacketCodec.decodeDiscoveryDatagram(noNewline, noNewline.size).tcpPort)

        val multiLine = (validLine + validLine).toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.decodeDiscoveryDatagram(multiLine, multiLine.size)
        }

        val badUtf8 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), '\n'.code.toByte())
        assertThrows(Exception::class.java) {
            PacketCodec.decodeDiscoveryDatagram(badUtf8, badUtf8.size)
        }

        val badPort = PacketCodec.encodeLine(ControlHandshake.packet(phone.copy(tcpPort = 9999))).toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            PacketCodec.decodeDiscoveryDatagram(badPort, badPort.size)
        }

        assertEquals("Pixel 9 Pro", PacketCodec.sanitizeDeviceName("Pixel: 9 (Pro)!"))
        assertEquals("Android Phone", PacketCodec.sanitizeDeviceName("...!!!"))
        assertEquals(32, PacketCodec.sanitizeDeviceName("a".repeat(40)).length)
    }

    @Test
    fun boundsFramesAndMatchesFerrysPairingCode() {
        val first = "alpha".toByteArray()
        val second = "beta".toByteArray()
        assertEquals("010D5010", pairingCode(first, second, 1_758_510_000))
        assertEquals("010D5010", pairingCode(second, first, 1_758_510_000))
        assertThrows(IOException::class.java) { ByteArray(9).inputStream().readPacket(maxBytes = 8) }
        assertThrows(IOException::class.java) { "{}".byteInputStream().readPacket() }

        val numeric = PacketCodec.encodeLine(ControlHandshake.packet(phone.copy(targetProtocolVersion = "8")))
            .replace("\"targetProtocolVersion\":\"8\"", "\"targetProtocolVersion\":8")
        assertEquals("8", ControlHandshake.readDialIdentity(numeric.byteInputStream(), mac).targetProtocolVersion)
    }

    private fun identityKey(
        deviceId: String,
        keyAlg: String = "RSA",
        keySize: Int = 2048,
        dname: String = "CN=$deviceId"
    ): KeyStore.PrivateKeyEntry {
        val file = temporary.root.toPath().resolve("$deviceId-$keyAlg-${System.nanoTime()}.p12")
        val keytool = Path.of(System.getProperty("java.home"), "bin", "keytool")
        val process = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-storetype", "PKCS12", "-keystore", file.toString(),
            "-storepass", "testing", "-alias", "peer", "-keyalg", keyAlg,
            "-keysize", keySize.toString(), "-dname", dname, "-validity", "2"
        ).redirectErrorStream(true).start()
        check(process.waitFor(20, TimeUnit.SECONDS)) { "keytool did not finish" }
        check(process.exitValue() == 0) { process.inputStream.bufferedReader().readText() }
        return KeyStore.getInstance(file.toFile(), "testing".toCharArray())
            .getEntry("peer", KeyStore.PasswordProtection("testing".toCharArray())) as KeyStore.PrivateKeyEntry
    }

    private companion object {
        val phone = IdentityBody("1".repeat(32), "Test Phone", DeviceType.PHONE)
        val mac = IdentityBody("2".repeat(32), "Test Mac", DeviceType.LAPTOP)
    }
}
