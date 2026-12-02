package com.androidmac.companion.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class FerryInteropTest {
    @get:Rule val temporary = TemporaryFolder()

    private class InteropProcess(
        private val process: Process,
        private val events: BlockingQueue<String>,
        private val stdin: BufferedWriter,
        val deviceId: String,
        val udpPort: Int,
        val tcpPort: Int
    ) : AutoCloseable {
        fun sendCommand(cmd: String) {
            stdin.write(cmd)
            stdin.newLine()
            stdin.flush()
        }

        fun awaitEvent(prefix: String, timeoutSec: Long = 15): String {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec)
            while (true) {
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(1)
                val line = events.poll(remainingMs, TimeUnit.MILLISECONDS)
                    ?: error("Timed out waiting for Rust event '$prefix'")
                if (line.startsWith(prefix)) return line
            }
        }

        override fun close() {
            runCatching { sendCommand("QUIT") }
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
        }
    }

    private class KotlinEvents : LanTransport.Events {
        val latestSession = AtomicReference<LanSession?>(null)
        val mismatches = mutableListOf<IdentityBody>()
        @Volatile private var connectLatch = CountDownLatch(1)
        @Volatile private var disconnectLatch = CountDownLatch(1)
        @Volatile private var mismatchLatch = CountDownLatch(1)
        @Volatile private var pairAckLatch = CountDownLatch(1)

        override fun discovered(identity: IdentityBody, address: InetAddress, paired: Boolean) {}

        override fun connected(session: LanSession) {
            latestSession.set(session)
            connectLatch.countDown()
        }

        override fun received(session: LanSession, packet: KdeConnectPacket) {
            if (packet.type == ProtocolConstants.TYPE_PAIR) {
                val body = PacketCodec.decodeBody<PairBody>(packet)
                if (body.pair) {
                    session.setPaired(true)
                    pairAckLatch.countDown()
                }
            }
        }

        override fun disconnected(session: LanSession) {
            disconnectLatch.countDown()
        }

        override fun certificateMismatch(identity: IdentityBody, address: InetAddress) {
            synchronized(mismatches) { mismatches.add(identity) }
            mismatchLatch.countDown()
        }

        override fun failed() {}

        fun resetConnection() {
            connectLatch = CountDownLatch(1)
        }

        fun resetDisconnect() {
            disconnectLatch = CountDownLatch(1)
        }

        fun awaitConnected(timeoutSec: Long = 15): LanSession {
            assertTrue("Kotlin timed out waiting for connected", connectLatch.await(timeoutSec, TimeUnit.SECONDS))
            return requireNotNull(latestSession.get())
        }

        fun awaitDisconnected(timeoutSec: Long = 15) {
            assertTrue("Kotlin timed out waiting for disconnected", disconnectLatch.await(timeoutSec, TimeUnit.SECONDS))
        }

        fun awaitPairAck(timeoutSec: Long = 15) {
            assertTrue("Kotlin timed out waiting for pair ack", pairAckLatch.await(timeoutSec, TimeUnit.SECONDS))
        }

        fun awaitMismatch(timeoutSec: Long = 15) {
            assertTrue("Kotlin timed out waiting for cert mismatch", mismatchLatch.await(timeoutSec, TimeUnit.SECONDS))
        }
    }

    @Test
    fun rustFerryAndKotlinLanTransportCompleteBidirectionalHandshakesPinningAndMismatch() {
        val bin = System.getProperty("ferry.interop.bin")
        Assume.assumeTrue("Skipping live Ferry interop test without -Dferry.interop.bin", !bin.isNullOrBlank())

        val binaryPath = requireNotNull(bin)
        val ferryDataDir = temporary.newFolder("ferry-data").toPath()
        val kotlinUdpPort = DatagramSocket(0, InetAddress.getLoopbackAddress()).use { it.localPort }

        val phoneId = "a".repeat(32)
        val phoneKey1 = identityKey(phoneId)
        val phoneKey2 = identityKey(phoneId)
        val phoneIdentity = IdentityBody(
            deviceId = phoneId,
            deviceName = "InteropPhone",
            deviceType = DeviceType.PHONE,
            incomingCapabilities = ProtocolConstants.defaultIncomingCapabilities,
            outgoingCapabilities = ProtocolConstants.defaultOutgoingCapabilities
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val loopback = InetAddress.getLoopbackAddress()

        val trust1 = InMemoryPeerTrustStore()
        val events1 = KotlinEvents()
        val kotlin1 = LanTransport(
            scope = scope,
            tls = PeerTls(phoneKey1),
            trust = trust1,
            localIdentity = phoneIdentity,
            events = events1,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = kotlinUdpPort,
                announcementTargets = emptyList(),
                tcpBindHost = loopback,
                tcpPorts = PEER_PORTS,
                allowedPeerTypes = setOf(DeviceType.LAPTOP, DeviceType.DESKTOP)
            )
        )

        var kotlin2: LanTransport? = null
        var kotlin3: LanTransport? = null
        var kotlin4: LanTransport? = null
        var rustProc: InteropProcess? = null

        try {
            runBlocking {
                kotlin1.start()
                kotlin1.awaitStarted()
            }
            rustProc = startRustPeer(binaryPath, ferryDataDir, kotlinUdpPort)
            val rust = rustProc

            // Direction 1: Kotlin announces to Rust Ferry -> Ferry dials Kotlin (rustls server <-> JSSE client).
            runBlocking {
                assertTrue(kotlin1.announceTo("127.0.0.1", rust.udpPort))
            }
            val session1 = events1.awaitConnected()
            assertEquals(rust.deviceId, session1.id)
            rust.awaitEvent("EVENT CONNECTED $phoneId false")

            // Initiate pairing from Kotlin -> verify exact 8-character verification code matches Ferry!
            val pairTs = System.currentTimeMillis() / 1000
            val kotlinCode = pairingCode(
                session1.localPublicKey,
                session1.certificate.publicKey.encoded,
                pairTs
            )
            session1.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_PAIR, PairBody(true, pairTs)))

            val reqLine = rust.awaitEvent("EVENT PAIR_REQUESTED ")
            val reqParts = reqLine.split(" ")
            val pairingId = reqParts[2]
            val rustDeviceId = reqParts[3]
            val rustCode = reqParts[4]
            assertEquals(phoneId, rustDeviceId)
            assertEquals(kotlinCode, rustCode)

            // Ferry accepts pairing; Kotlin receives pair=true and pins Ferry's cert.
            rust.sendCommand("ACCEPT $pairingId")
            events1.awaitPairAck()
            rust.awaitEvent("EVENT PAIRED $phoneId")
            trust1.remember(
                TrustedPeerRecord(
                    deviceId = rust.deviceId,
                    certificateDer = session1.certificate.encoded,
                    deviceName = session1.identity.deviceName,
                    deviceType = session1.identity.deviceType,
                    lastTrustedProtocolVersion = session1.identity.protocolVersion,
                    lastAddress = "127.0.0.1",
                    lastPort = rust.tcpPort
                )
            )

            // Send encrypted battery packet over mTLS and confirm Ferry receives it.
            session1.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_BATTERY, BatteryBody(88, true)))
            val bat1 = rust.awaitEvent("EVENT BATTERY $phoneId ")
            assertEquals("EVENT BATTERY $phoneId 88 true", bat1)

            // Close Kotlin 1 and wait for Ferry to see disconnect.
            val pinnedMacCert = session1.certificate.encoded
            kotlin1.close()
            rust.awaitEvent("EVENT DISCONNECTED $phoneId")

            // Direction 2: Kotlin 2 restarts with the same phoneKey1 and pinned Mac cert;
            // Ferry announces to Kotlin 2 -> Kotlin dials Ferry (JSSE server <-> rustls client) with NO re-pairing!
            val trust2 = InMemoryPeerTrustStore(
                listOf(
                    TrustedPeerRecord(
                        deviceId = rust.deviceId,
                        certificateDer = pinnedMacCert,
                        deviceName = "InteropMac",
                        deviceType = DeviceType.LAPTOP
                    )
                )
            )
            val events2 = KotlinEvents()
            kotlin2 = LanTransport(
                scope = scope,
                tls = PeerTls(phoneKey1),
                trust = trust2,
                localIdentity = phoneIdentity,
                events = events2,
                config = LanConfig(
                    discoveryBindHost = loopback,
                    discoveryPort = kotlinUdpPort,
                    announcementTargets = emptyList(),
                    tcpBindHost = loopback,
                    tcpPorts = PEER_PORTS,
                    allowedPeerTypes = setOf(DeviceType.LAPTOP, DeviceType.DESKTOP)
                )
            )
            runBlocking {
                kotlin2!!.start()
                kotlin2!!.awaitStarted()
            }
            rust.sendCommand("ANNOUNCE_TO 127.0.0.1")
            val session2 = events2.awaitConnected()
            assertTrue(session2.paired)
            rust.awaitEvent("EVENT CONNECTED $phoneId true")

            session2.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_BATTERY, BatteryBody(77, false)))
            val bat2 = rust.awaitEvent("EVENT BATTERY $phoneId ")
            assertEquals("EVENT BATTERY $phoneId 77 false", bat2)

            kotlin2!!.close()
            rust.awaitEvent("EVENT DISCONNECTED $phoneId")

            // Certificate mismatch check 1 (Kotlin pin mismatch):
            // Kotlin 3 uses the legitimate phoneKey1 (so Ferry accepts Kotlin's server cert and presents Ferry's cert)
            // while pinning the wrong cert for Ferry.
            val badMacPin = (phoneKey2.certificate as X509Certificate).encoded
            val trust3 = InMemoryPeerTrustStore(
                listOf(
                    TrustedPeerRecord(
                        deviceId = rust.deviceId,
                        certificateDer = badMacPin,
                        deviceName = "InteropMac",
                        deviceType = DeviceType.LAPTOP
                    )
                )
            )
            val events3 = KotlinEvents()
            kotlin3 = LanTransport(
                scope = scope,
                tls = PeerTls(phoneKey1),
                trust = trust3,
                localIdentity = phoneIdentity,
                events = events3,
                config = LanConfig(
                    discoveryBindHost = loopback,
                    discoveryPort = kotlinUdpPort,
                    announcementTargets = emptyList(),
                    tcpBindHost = loopback,
                    tcpPorts = PEER_PORTS,
                    allowedPeerTypes = setOf(DeviceType.LAPTOP, DeviceType.DESKTOP)
                )
            )
            runBlocking {
                kotlin3!!.start()
                kotlin3!!.awaitStarted()
            }
            rust.sendCommand("ANNOUNCE_TO 127.0.0.1")
            events3.awaitMismatch()
            assertEquals(null, events3.latestSession.get())
            kotlin3!!.close()

            // Certificate mismatch check 2 (Ferry pin mismatch):
            // Kotlin 4 uses a changed cert (phoneKey2) for phoneId and pins the real Mac cert;
            // Ferry dials Kotlin 4 and rejects phoneKey2.
            val trust4 = InMemoryPeerTrustStore(
                listOf(
                    TrustedPeerRecord(
                        deviceId = rust.deviceId,
                        certificateDer = pinnedMacCert,
                        deviceName = "InteropMac",
                        deviceType = DeviceType.LAPTOP
                    )
                )
            )
            val events4 = KotlinEvents()
            kotlin4 = LanTransport(
                scope = scope,
                tls = PeerTls(phoneKey2),
                trust = trust4,
                localIdentity = phoneIdentity,
                events = events4,
                config = LanConfig(
                    discoveryBindHost = loopback,
                    discoveryPort = kotlinUdpPort,
                    announcementTargets = emptyList(),
                    tcpBindHost = loopback,
                    tcpPorts = PEER_PORTS,
                    allowedPeerTypes = setOf(DeviceType.LAPTOP, DeviceType.DESKTOP)
                )
            )
            runBlocking {
                kotlin4!!.start()
                kotlin4!!.awaitStarted()
                assertTrue(kotlin4!!.announceTo("127.0.0.1", rust.udpPort))
                delay(500)
            }
            assertEquals(null, events4.latestSession.get())
        } finally {
            kotlin1.close()
            kotlin2?.close()
            kotlin3?.close()
            kotlin4?.close()
            rustProc?.close()
            scope.cancel()
        }
    }

    private fun startRustPeer(binaryPath: String, dataDir: Path, kotlinUdpPort: Int): InteropProcess {
        val process = ProcessBuilder(
            binaryPath,
            "--data-dir", dataDir.toAbsolutePath().toString(),
            "--kotlin-udp-port", kotlinUdpPort.toString()
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()

        val events = LinkedBlockingQueue<String>()
        val stdout = BufferedReader(InputStreamReader(process.inputStream))
        val readyLine = stdout.readLine() ?: error("Rust interop_peer exited before printing READY")
        val parts = readyLine.split(" ")
        check(parts.size == 4 && parts[0] == "READY") { "Unexpected READY line: $readyLine" }

        Thread {
            try {
                while (true) {
                    val line = stdout.readLine() ?: break
                    events.put(line)
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        val stdin = BufferedWriter(OutputStreamWriter(process.outputStream))
        return InteropProcess(
            process = process,
            events = events,
            stdin = stdin,
            deviceId = parts[1],
            udpPort = parts[2].toInt(),
            tcpPort = parts[3].toInt()
        )
    }

    private fun identityKey(deviceId: String): KeyStore.PrivateKeyEntry {
        val file = temporary.root.toPath().resolve("$deviceId-${System.nanoTime()}.p12")
        val keytool = Path.of(System.getProperty("java.home"), "bin", "keytool")
        val process = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-storetype", "PKCS12", "-keystore", file.toString(),
            "-storepass", "testing", "-alias", "peer", "-keyalg", "RSA",
            "-keysize", "2048", "-dname", "CN=$deviceId", "-validity", "2"
        ).redirectErrorStream(true).start()
        check(process.waitFor(20, TimeUnit.SECONDS)) { "keytool did not finish" }
        check(process.exitValue() == 0) { process.inputStream.bufferedReader().readText() }
        return KeyStore.getInstance(file.toFile(), "testing".toCharArray())
            .getEntry("peer", KeyStore.PasswordProtection("testing".toCharArray())) as KeyStore.PrivateKeyEntry
    }
}
