package com.androidmac.companion.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Path
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket

class LanTransportTest {
    @get:Rule val temporary = TemporaryFolder()

    private class RecordingEvents : LanTransport.Events {
        val discovered = CopyOnWriteArrayList<IdentityBody>()
        val connected = CopyOnWriteArrayList<LanSession>()
        val packets = CopyOnWriteArrayList<Pair<LanSession, KdeConnectPacket>>()
        val disconnected = CopyOnWriteArrayList<LanSession>()
        val mismatches = CopyOnWriteArrayList<IdentityBody>()
        @Volatile var failedCount = 0

        private val latestSession = AtomicReference<LanSession?>(null)
        @Volatile private var connectLatch = CountDownLatch(1)
        @Volatile private var disconnectLatch = CountDownLatch(1)
        @Volatile private var mismatchLatch = CountDownLatch(1)
        @Volatile private var packetLatch = CountDownLatch(1)

        override fun discovered(identity: IdentityBody, address: InetAddress, paired: Boolean) {
            discovered.add(identity)
        }

        override fun connected(session: LanSession) {
            connected.add(session)
            latestSession.set(session)
            connectLatch.countDown()
        }

        override fun received(session: LanSession, packet: KdeConnectPacket) {
            packets.add(session to packet)
            packetLatch.countDown()
        }

        override fun disconnected(session: LanSession) {
            disconnected.add(session)
            disconnectLatch.countDown()
        }

        override fun certificateMismatch(identity: IdentityBody, address: InetAddress) {
            mismatches.add(identity)
            mismatchLatch.countDown()
        }

        override fun failed() {
            failedCount++
        }

        fun resetConnected() {
            connectLatch = CountDownLatch(1)
        }

        fun resetDisconnected() {
            disconnectLatch = CountDownLatch(1)
        }

        fun resetMismatch() {
            mismatchLatch = CountDownLatch(1)
        }

        fun resetPacket() {
            packetLatch = CountDownLatch(1)
        }

        fun awaitConnected(timeoutSec: Long = 10): LanSession {
            assertTrue("Timed out waiting for connected", connectLatch.await(timeoutSec, TimeUnit.SECONDS))
            return requireNotNull(latestSession.get())
        }

        fun awaitDisconnected(timeoutSec: Long = 10) {
            assertTrue("Timed out waiting for disconnected", disconnectLatch.await(timeoutSec, TimeUnit.SECONDS))
        }

        fun awaitMismatch(timeoutSec: Long = 10) {
            assertTrue("Timed out waiting for certificate mismatch", mismatchLatch.await(timeoutSec, TimeUnit.SECONDS))
        }

        fun awaitPacket(timeoutSec: Long = 10): Pair<LanSession, KdeConnectPacket> {
            assertTrue("Timed out waiting for packet", packetLatch.await(timeoutSec, TimeUnit.SECONDS))
            return packets.last()
        }
    }

    @Test
    fun bidirectionalDiscoveryBreaksTieAndExchangesPackets() {
        runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val loopback = InetAddress.getLoopbackAddress()
        val udpA = freeUdpPort()
        val udpB = freeUdpPort()
        val idA = "a".repeat(32)
        val idB = "b".repeat(32)
        val keyA = identityKey(idA)
        val keyB = identityKey(idB)
        val trustA = InMemoryPeerTrustStore()
        val trustB = InMemoryPeerTrustStore()
        val eventsA = RecordingEvents()
        val eventsB = RecordingEvents()

        val peerA = LanTransport(
            scope = scope,
            tls = PeerTls(keyA),
            trust = trustA,
            localIdentity = identity(idA, "Peer A", DeviceType.PHONE),
            events = eventsA,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = udpA,
                announcementTargets = listOf(InetSocketAddress(loopback, udpB)),
                tcpBindHost = loopback,
                tcpPorts = 18000..18100,
                allowedPeerTypes = setOf(DeviceType.LAPTOP)
            )
        )
        val peerB = LanTransport(
            scope = scope,
            tls = PeerTls(keyB),
            trust = trustB,
            localIdentity = identity(idB, "Peer B", DeviceType.LAPTOP),
            events = eventsB,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = udpB,
                announcementTargets = listOf(InetSocketAddress(loopback, udpA)),
                tcpBindHost = loopback,
                tcpPorts = 18000..18100,
                allowedPeerTypes = setOf(DeviceType.PHONE)
            )
        )

        try {
            peerA.start()
            peerB.start()
            peerA.awaitStarted()
            peerB.awaitStarted()

            val sessionA = eventsA.awaitConnected()
            val sessionB = eventsB.awaitConnected()
            assertEquals(idB, sessionA.id)
            assertEquals(idA, sessionB.id)

            // Pair both sides via kdeconnect.pair and send a battery packet.
            sessionA.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_PAIR, PairBody(true, 100L)))
            val (_, pairReq) = eventsB.awaitPacket()
            assertEquals(ProtocolConstants.TYPE_PAIR, pairReq.type)

            eventsA.resetPacket()
            sessionB.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_PAIR, PairBody(true, null)))
            val (_, pairAcc) = eventsA.awaitPacket()
            assertEquals(ProtocolConstants.TYPE_PAIR, pairAcc.type)

            sessionA.setPaired(true)
            sessionB.setPaired(true)
            eventsB.resetPacket()
            sessionA.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_BATTERY, BatteryBody(91, true)))
            val (_, batteryPkt) = eventsB.awaitPacket()
            assertEquals(BatteryBody(91, true), PacketCodec.decodeBody<BatteryBody>(batteryPkt))
            assertEquals(0, eventsA.failedCount)
            assertEquals(0, eventsB.failedCount)
        } finally {
            peerA.close()
            peerB.close()
            scope.cancel()
        }
        }
    }

    @Test
    fun unicastAnnounceToConnectsWithoutBroadcastAndHandlesPinMismatch() {
        runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val loopback = InetAddress.getLoopbackAddress()
        val idA = "a".repeat(32)
        val idB = "b".repeat(32)
        val keyA = identityKey(idA)
        val keyB = identityKey(idB)
        val trustA = InMemoryPeerTrustStore()
        val trustB = InMemoryPeerTrustStore()
        val eventsA = RecordingEvents()
        val eventsB = RecordingEvents()

        val peerA = LanTransport(
            scope = scope,
            tls = PeerTls(keyA),
            trust = trustA,
            localIdentity = identity(idA, "Peer A", DeviceType.PHONE),
            events = eventsA,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = 0,
                announcementTargets = emptyList(),
                tcpBindHost = loopback,
                tcpPorts = 18101..18200,
                allowedPeerTypes = setOf(DeviceType.LAPTOP)
            )
        )
        val peerB = LanTransport(
            scope = scope,
            tls = PeerTls(keyB),
            trust = trustB,
            localIdentity = identity(idB, "Peer B", DeviceType.LAPTOP),
            events = eventsB,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = 0,
                announcementTargets = emptyList(),
                tcpBindHost = loopback,
                tcpPorts = 18101..18200,
                allowedPeerTypes = setOf(DeviceType.PHONE)
            )
        )

        var peerB2: LanTransport? = null
        try {
            peerA.start()
            peerB.start()
            peerA.awaitStarted()
            peerB.awaitStarted()

            assertFalse(peerA.announceTo("0.0.0.0", peerB.localDiscoveryPort))
            assertTrue(peerA.announceTo("127.0.0.1", peerB.localDiscoveryPort))

            val sessionA = eventsA.awaitConnected()
            val sessionB = eventsB.awaitConnected()
            assertTrue(sessionA.identity.deviceId == idB)
            assertTrue(sessionB.identity.deviceId == idA)

            // Pin peer B in peer A's trust store, then shut down peer B and replace with a new keypair for idB.
            trustA.remember(
                TrustedPeerRecord(
                    deviceId = idB,
                    certificateDer = keyB.certificate.encoded,
                    deviceName = "Peer B",
                    deviceType = DeviceType.LAPTOP
                )
            )
            eventsA.resetDisconnected()
            peerB.close()
            eventsA.awaitDisconnected()

            val changedKeyB = identityKey(idB)
            val eventsB2 = RecordingEvents()
            peerB2 = LanTransport(
                scope = scope,
                tls = PeerTls(changedKeyB),
                trust = InMemoryPeerTrustStore(),
                localIdentity = identity(idB, "Peer B", DeviceType.LAPTOP),
                events = eventsB2,
                config = LanConfig(
                    discoveryBindHost = loopback,
                    discoveryPort = 0,
                    announcementTargets = emptyList(),
                    tcpBindHost = loopback,
                    tcpPorts = 18101..18200,
                    allowedPeerTypes = setOf(DeviceType.PHONE),
                    certMismatchBackoffMs = 60_000L
                )
            )
            peerB2.start()
            peerB2.awaitStarted()

            eventsA.resetConnected()
            assertTrue(peerA.announceTo("127.0.0.1", peerB2.localDiscoveryPort))
            eventsA.awaitMismatch()
            assertTrue(eventsA.mismatches.any { it.deviceId == idB })
            // Verify Peer A's cert-mismatch backoff prevents immediate retry when peer B2 announces again.
            assertTrue(peerB2.announceTo("127.0.0.1", peerA.localDiscoveryPort))
            delay(250)
            assertEquals(1, eventsA.connected.size)

            // Forget peer B, reset backoff on peer A, and have peer B2 announce -> peer A dials and connects cleanly!
            trustA.forget(idB)
            peerA.resetBackoff(idB)
            assertTrue(peerB2.announceTo("127.0.0.1", peerA.localDiscoveryPort))
            val newSessionA = eventsA.awaitConnected()
            assertEquals(idB, newSessionA.id)
        } finally {
            peerA.close()
            peerB.close()
            peerB2?.close()
            scope.cancel()
        }
        }
    }

    @Test
    fun authenticatedTakeoverReplacesStaleSessionAndNetworkCallbacksRecover() {
        runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val loopback = InetAddress.getLoopbackAddress()
        val idA = "a".repeat(32)
        val idB = "b".repeat(32)
        val keyA = identityKey(idA)
        val keyB = identityKey(idB)
        val trustA = InMemoryPeerTrustStore(
            listOf(TrustedPeerRecord(idB, keyB.certificate.encoded, "Peer B", DeviceType.LAPTOP))
        )
        val trustB = InMemoryPeerTrustStore(
            listOf(TrustedPeerRecord(idA, keyA.certificate.encoded, "Peer A", DeviceType.PHONE))
        )
        val eventsA = RecordingEvents()
        val eventsB = RecordingEvents()

        val peerA = LanTransport(
            scope = scope,
            tls = PeerTls(keyA),
            trust = trustA,
            localIdentity = identity(idA, "Peer A", DeviceType.PHONE),
            events = eventsA,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = 0,
                announcementTargets = emptyList(),
                tcpBindHost = loopback,
                tcpPorts = 18201..18300,
                allowedPeerTypes = setOf(DeviceType.LAPTOP)
            )
        )
        val peerB = LanTransport(
            scope = scope,
            tls = PeerTls(keyB),
            trust = trustB,
            localIdentity = identity(idB, "Peer B", DeviceType.LAPTOP),
            events = eventsB,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = 0,
                announcementTargets = emptyList(),
                tcpBindHost = loopback,
                tcpPorts = 18201..18300,
                allowedPeerTypes = setOf(DeviceType.PHONE)
            )
        )

        var takeoverSocket: Socket? = null
        var takeoverTls: SSLSocket? = null
        try {
            peerA.start()
            peerB.start()
            peerA.awaitStarted()
            peerB.awaitStarted()

            assertTrue(peerA.announceTo("127.0.0.1", peerB.localDiscoveryPort))
            val firstSessionA = eventsA.awaitConnected()
            eventsB.awaitConnected()

            // Verify impostors with wrong certificates for idB cannot displace firstSessionA or poison backoff.
            val impostorKeyB = identityKey(idB)
            val peerAIdentity = identity(idA, "Peer A", DeviceType.PHONE)
            val peerBIdentity = identity(idB, "Peer B", DeviceType.LAPTOP)
            val impostorIdentity = identity(idB, "Impostor B", DeviceType.LAPTOP)
            repeat(3) {
                Socket(loopback, peerA.localTcpPort).use { raw ->
                    raw.soTimeout = 3_000
                    ControlHandshake.writeDialIdentity(raw.getOutputStream(), impostorIdentity, peerAIdentity)
                    val failed = runCatching {
                        PeerTls(impostorKeyB).handshake(raw, false, idA, keyA.certificate.encoded)
                    }
                    assertTrue(failed.isFailure)
                }
            }
            assertTrue(eventsA.disconnected.isEmpty())
            assertTrue(eventsA.mismatches.isEmpty())

            // Now simulate a legitimate pinned takeover from Peer B with the pinned keyB while firstSessionA is still live.
            eventsA.resetConnected()
            eventsA.resetDisconnected()
            eventsB.resetDisconnected()
            val socket = Socket(loopback, peerA.localTcpPort).also { takeoverSocket = it }
            socket.soTimeout = 5_000
            ControlHandshake.writeDialIdentity(socket.getOutputStream(), peerBIdentity, peerAIdentity)
            val tls = PeerTls(keyB).handshake(socket, false, idA, keyA.certificate.encoded).also { takeoverTls = it }
            ControlHandshake.exchangeIdentity(tls.getInputStream(), tls.getOutputStream(), peerBIdentity, peerAIdentity)

            val replacementSessionA = eventsA.awaitConnected()
            assertTrue(replacementSessionA !== firstSessionA)
            eventsA.awaitDisconnected()
            assertTrue(eventsA.disconnected.any { it === firstSessionA })
            eventsB.awaitDisconnected()

            // Verify onNetworkLost drops the live session cleanly and onNetworkChanged recovers.
            eventsA.resetDisconnected()
            peerA.onNetworkLost()
            eventsA.awaitDisconnected()
            tls.close()
            socket.close()

            withTimeout(5_000) {
                eventsA.resetConnected()
                peerA.announceTo("127.0.0.1", peerB.localDiscoveryPort)
                eventsA.awaitConnected()
            }
        } finally {
            runCatching { takeoverTls?.close() }
            runCatching { takeoverSocket?.close() }
            peerA.close()
            peerB.close()
            scope.cancel()
        }
        }
    }

    @Test
    fun onNetworkChangedRecoversConnectionAfterNetworkLost() {
        runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val loopback = InetAddress.getLoopbackAddress()
        val udpA = freeUdpPort()
        val udpB = freeUdpPort()
        val idA = "a".repeat(32)
        val idB = "b".repeat(32)
        val keyA = identityKey(idA)
        val keyB = identityKey(idB)
        val trustA = InMemoryPeerTrustStore(
            listOf(TrustedPeerRecord(idB, keyB.certificate.encoded, "Peer B", DeviceType.LAPTOP))
        )
        val trustB = InMemoryPeerTrustStore(
            listOf(TrustedPeerRecord(idA, keyA.certificate.encoded, "Peer A", DeviceType.PHONE))
        )
        val eventsA = RecordingEvents()
        val eventsB = RecordingEvents()

        val peerA = LanTransport(
            scope = scope,
            tls = PeerTls(keyA),
            trust = trustA,
            localIdentity = identity(idA, "Peer A", DeviceType.PHONE),
            events = eventsA,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = udpA,
                announcementTargets = listOf(InetSocketAddress(loopback, udpB)),
                tcpBindHost = loopback,
                tcpPorts = 18301..18400,
                announceIntervalMs = 60_000L,
                allowedPeerTypes = setOf(DeviceType.LAPTOP)
            )
        )
        val peerB = LanTransport(
            scope = scope,
            tls = PeerTls(keyB),
            trust = trustB,
            localIdentity = identity(idB, "Peer B", DeviceType.LAPTOP),
            events = eventsB,
            config = LanConfig(
                discoveryBindHost = loopback,
                discoveryPort = udpB,
                announcementTargets = listOf(InetSocketAddress(loopback, udpA)),
                tcpBindHost = loopback,
                tcpPorts = 18301..18400,
                announceIntervalMs = 60_000L,
                allowedPeerTypes = setOf(DeviceType.PHONE)
            )
        )

        try {
            peerA.start()
            peerB.start()
            peerA.awaitStarted()
            peerB.awaitStarted()

            eventsA.awaitConnected()
            eventsB.awaitConnected()

            eventsA.resetConnected()
            eventsB.resetConnected()
            eventsA.resetDisconnected()
            eventsB.resetDisconnected()

            peerA.onNetworkLost()
            eventsA.awaitDisconnected()
            eventsB.awaitDisconnected()

            peerA.onNetworkChanged()
            eventsA.awaitConnected()
            eventsB.awaitConnected()
            assertEquals(0, eventsA.failedCount)
            assertEquals(0, eventsB.failedCount)
        } finally {
            peerA.close()
            peerB.close()
            scope.cancel()
        }
        }
    }

    private fun freeUdpPort(): Int = DatagramSocket(0, InetAddress.getLoopbackAddress()).use { it.localPort }

    private fun identity(deviceId: String, name: String, type: DeviceType): IdentityBody =
        IdentityBody(
            deviceId = deviceId,
            deviceName = name,
            deviceType = type,
            incomingCapabilities = ProtocolConstants.defaultIncomingCapabilities,
            outgoingCapabilities = ProtocolConstants.defaultOutgoingCapabilities
        )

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
