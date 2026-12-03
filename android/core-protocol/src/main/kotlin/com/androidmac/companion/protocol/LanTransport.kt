package com.androidmac.companion.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

val PEER_PORTS = ProtocolConstants.TCP_PORT_MIN..ProtocolConstants.TCP_PORT_MAX
const val HANDSHAKE_TIMEOUT_MS = 5_000

fun bindPeerPort(
    bindHost: InetAddress? = null,
    ports: IntRange = PEER_PORTS
): ServerSocket {
    for (port in ports) {
        val listener = ServerSocket()
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress(bindHost, port))
            return listener
        } catch (failure: IOException) {
            listener.close()
            if (failure !is BindException) throw failure
        }
    }
    throw IOException("No free companion port")
}

class SocketGroup : Closeable {
    private val sockets = mutableSetOf<Closeable>()
    private var closed = false

    @Synchronized
    fun add(socket: Closeable) {
        if (closed) {
            runCatching { socket.close() }
            throw IOException("Connection closed")
        }
        sockets.add(socket)
    }

    @Synchronized
    fun remove(socket: Closeable) {
        sockets.remove(socket)
    }

    override fun close() {
        val open = synchronized(this) {
            closed = true
            sockets.toList().also { sockets.clear() }
        }
        open.forEach { runCatching { it.close() } }
    }
}

class LanSession(
    val identity: IdentityBody,
    private val socket: SSLSocket,
    private val tls: PeerTls,
    initiallyPaired: Boolean
) : Closeable {
    val id: String get() = identity.deviceId
    val address: InetAddress get() = socket.inetAddress
    val certificate = socket.session.peerCertificates.single() as X509Certificate
    val localPublicKey: ByteArray get() = tls.publicKey
    @Volatile var paired: Boolean = initiallyPaired
        private set

    private val writer = socket.getOutputStream().buffered()
    private val writeLock = Any()
    private var payloads = SocketGroup()

    fun send(packet: KdeConnectPacket) = synchronized(writeLock) {
        writer.writePacket(packet)
    }

    fun canSend(type: String): Boolean = paired && type in identity.incomingCapabilities

    @Synchronized
    fun setPaired(value: Boolean) {
        paired = value
        if (!value) {
            payloads.close()
            payloads = SocketGroup()
        }
    }

    @Synchronized
    fun payloadSockets(): SocketGroup {
        if (!paired) throw IOException("Device is no longer paired")
        return payloads
    }

    fun securePayload(socket: Socket, client: Boolean): SSLSocket =
        tls.handshake(socket, client, id, certificate.encoded)

    override fun close() {
        setPaired(false)
        socket.close()
    }
}

data class LanConfig(
    val discoveryBindHost: InetAddress? = null,
    val discoveryPort: Int = ProtocolConstants.DISCOVERY_UDP_PORT,
    val announcementTargets: List<InetSocketAddress>? = null,
    val tcpBindHost: InetAddress? = null,
    val tcpPorts: IntRange = PEER_PORTS,
    val announceIntervalMs: Long = 5_000L,
    val handshakeTimeoutMs: Int = HANDSHAKE_TIMEOUT_MS,
    val maxConcurrentConnections: Int = 16,
    val initialBackoffMs: Long = 1_000L,
    val maxBackoffMs: Long = 30_000L,
    val certMismatchBackoffMs: Long = 60_000L,
    val allowedPeerTypes: Set<DeviceType> = setOf(DeviceType.DESKTOP, DeviceType.LAPTOP),
    val unicastReplyCooldownMs: Long = 2_000L
)

class LanTransport(
    private val scope: CoroutineScope,
    private val tls: PeerTls,
    private val trust: PeerTrustStore,
    private val localIdentity: IdentityBody,
    private val events: Events,
    private val config: LanConfig = LanConfig()
) : Closeable {
    interface Events {
        fun discovered(identity: IdentityBody, address: InetAddress, paired: Boolean)
        fun connected(session: LanSession)
        fun received(session: LanSession, packet: KdeConnectPacket)
        fun disconnected(session: LanSession)
        fun certificateMismatch(identity: IdentityBody, address: InetAddress) {}
        fun failed()
    }

    private sealed interface AnnouncementTrigger {
        data object Broadcast : AnnouncementTrigger
        data class Unicast(val address: InetAddress, val port: Int) : AnnouncementTrigger
    }

    private data class Reservation(
        val socket: Socket,
        val outgoing: Boolean,
        val replacement: Boolean = false,
        @Volatile var live: Boolean = false,
        @Volatile var peerAddress: InetAddress? = null,
        @Volatile var peerPort: Int? = null,
        @Volatile var secureSocket: SSLSocket? = null
    )

    private data class BackoffState(
        val failures: Int,
        val nextAttemptMs: Long,
        val certMismatch: Boolean
    )

    private val sockets = SocketGroup()
    private val reservations = mutableMapOf<String, Reservation>()
    private val replacements = mutableMapOf<String, MutableSet<Reservation>>()
    private val backoff = ConcurrentHashMap<String, BackoffState>()
    private val lastUnicastReplyMs = ConcurrentHashMap<String, Long>()
    private val capacity = Semaphore(config.maxConcurrentConnections)
    private val announcementChannel = Channel<AnnouncementTrigger>(
        capacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val startedSignal = CompletableDeferred<Unit>()
    private val networkChangeLock = Any()
    private var networkFollowUpJob: Job? = null

    @Volatile var localTcpPort: Int = 0
        private set
    @Volatile var localDiscoveryPort: Int = 0
        private set
    @Volatile private var closed = false

    fun start() {
        scope.launch(Dispatchers.IO) {
            try {
                val listener = bindPeerPort(config.tcpBindHost, config.tcpPorts)
                sockets.add(listener)
                val udp = DatagramSocket(null)
                sockets.add(udp)
                udp.reuseAddress = true
                udp.broadcast = true
                udp.bind(InetSocketAddress(config.discoveryBindHost, config.discoveryPort))
                localTcpPort = listener.localPort
                localDiscoveryPort = udp.localPort

                val announcement = localIdentity.copy(tcpPort = listener.localPort)
                startedSignal.complete(Unit)

                launch { runResilientListener { acceptConnections(listener, announcement) } }
                launch { runResilientListener { listenForPeers(udp, announcement) } }

                announcementChannel.trySend(AnnouncementTrigger.Broadcast)
                var nextPeriodicMs = System.currentTimeMillis() + config.announceIntervalMs
                while (isActive && !closed && !udp.isClosed) {
                    val waitMs = (nextPeriodicMs - System.currentTimeMillis()).coerceAtLeast(0L)
                    val trigger: AnnouncementTrigger? = if (waitMs > 0L) {
                        withTimeoutOrNull(waitMs) { announcementChannel.receiveCatching().getOrNull() }
                    } else {
                        announcementChannel.tryReceive().getOrNull()
                    }
                    if (closed || udp.isClosed) break
                    val effective = trigger ?: AnnouncementTrigger.Broadcast.also {
                        nextPeriodicMs = System.currentTimeMillis() + config.announceIntervalMs
                    }
                    when (effective) {
                        AnnouncementTrigger.Broadcast -> {
                            sendBroadcastAnnouncement(udp, announcement)
                            nextPeriodicMs = System.currentTimeMillis() + config.announceIntervalMs
                        }
                        is AnnouncementTrigger.Unicast -> {
                            sendAnnouncementTo(udp, announcement, InetSocketAddress(effective.address, effective.port))
                        }
                    }
                }
            } catch (failure: IOException) {
                if (!startedSignal.isCompleted) startedSignal.completeExceptionally(failure)
                if (!closed && isActive) events.failed()
            } catch (failure: SecurityException) {
                if (!startedSignal.isCompleted) startedSignal.completeExceptionally(failure)
                if (!closed && isActive) events.failed()
            } finally {
                if (!startedSignal.isCompleted) {
                    startedSignal.completeExceptionally(IOException("Transport closed before starting"))
                }
                close()
            }
        }
    }

    suspend fun awaitStarted() {
        startedSignal.await()
    }

    fun announceNow() {
        if (closed) return
        clearTransientBackoff()
        announcementChannel.trySend(AnnouncementTrigger.Broadcast)
    }

    suspend fun announceTo(host: String, port: Int = config.discoveryPort): Boolean {
        if (closed || host.isBlank() || port !in 1..65535) return false
        val addresses = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { InetAddress.getAllByName(host.trim()).toList() }.getOrDefault(emptyList())
        }.filter(::isUnicastIpv4)
        if (addresses.isEmpty()) return false
        clearTransientBackoff()
        addresses.forEach { addr ->
            announcementChannel.trySend(AnnouncementTrigger.Unicast(addr, port))
        }
        return true
    }

    fun resetBackoff(deviceId: String) {
        backoff.remove(deviceId)
    }

    fun onNetworkChanged() {
        if (closed) return
        clearTransientBackoff()
        announcementChannel.trySend(AnnouncementTrigger.Broadcast)
        synchronized(networkChangeLock) {
            networkFollowUpJob?.cancel()
            networkFollowUpJob = scope.launch(Dispatchers.IO) {
                delay(2_000L)
                if (!closed) {
                    clearTransientBackoff()
                    announcementChannel.trySend(AnnouncementTrigger.Broadcast)
                }
            }
        }
    }

    fun onNetworkLost() {
        val liveSockets = synchronized(reservations) {
            reservations.values.filter { it.live }.map { it.secureSocket to it.socket }
        }
        liveSockets.forEach { (secure, raw) ->
            runCatching { secure?.close() }
            runCatching { raw.close() }
        }
    }

    private fun runResilientListener(listen: () -> Unit) {
        var consecutiveErrors = 0
        while (!closed) {
            try {
                listen()
                return
            } catch (_: IOException) {
                if (closed) return
                consecutiveErrors++
                if (consecutiveErrors > 10) {
                    events.failed()
                    close()
                    return
                }
                Thread.sleep(100)
            } catch (_: SecurityException) {
                if (!closed) {
                    events.failed()
                    close()
                }
                return
            }
        }
    }

    private fun acceptConnections(listener: ServerSocket, announcement: IdentityBody) {
        while (!listener.isClosed && !closed) {
            val socket = listener.accept()
            if (capacity.tryAcquire()) {
                serve(socket, null, announcement)
            } else {
                runCatching { socket.close() }
            }
        }
    }

    private fun listenForPeers(udp: DatagramSocket, announcement: IdentityBody) {
        val buffer = ByteArray(MAX_IDENTITY_BYTES + 2)
        while (!udp.isClosed && !closed) {
            val frame = DatagramPacket(buffer, buffer.size)
            udp.receive(frame)
            val peer = runCatching {
                PacketCodec.decodeDiscoveryDatagram(buffer, frame.length, config.tcpPorts)
            }.getOrNull() ?: continue
            val port = peer.tcpPort?.takeIf { it in config.tcpPorts } ?: continue
            if (peer.deviceId == localIdentity.deviceId) continue
            if (peer.deviceType !in config.allowedPeerTypes) continue

            val trusted = trust.get(peer.deviceId)
            events.discovered(peer, frame.address, trusted != null)

            val live = synchronized(reservations) {
                reservations[peer.deviceId]?.takeIf { it.live }
            }
            if (live != null) {
                if (trusted != null) {
                    if (frame.address != live.peerAddress || port != live.peerPort) {
                        if (!isBackedOff(peer.deviceId) && capacity.tryAcquire()) {
                            val socket = Socket()
                            val reservation = reserveReplacement(peer.deviceId, socket, outgoing = true)
                            if (reservation == null) {
                                runCatching { socket.close() }
                                capacity.release()
                            } else {
                                serve(socket, peer, announcement, InetSocketAddress(frame.address, port), reservation)
                            }
                        }
                    } else {
                        val now = System.currentTimeMillis()
                        val lastReply = lastUnicastReplyMs[peer.deviceId] ?: 0L
                        if (now - lastReply >= config.unicastReplyCooldownMs) {
                            lastUnicastReplyMs[peer.deviceId] = now
                            val replyPort = if (config.announcementTargets == null) config.discoveryPort else frame.port
                            if (replyPort in 1..65535) {
                                announcementChannel.trySend(AnnouncementTrigger.Unicast(frame.address, replyPort))
                            }
                        }
                    }
                }
                continue
            }

            if (isBackedOff(peer.deviceId)) continue
            if (!capacity.tryAcquire()) continue
            val socket = Socket()
            val reservation = reserve(peer.deviceId, socket, outgoing = true)
            if (reservation == null) {
                runCatching { socket.close() }
                capacity.release()
                continue
            }
            serve(socket, peer, announcement, InetSocketAddress(frame.address, port), reservation)
        }
    }

    private fun serve(
        socket: Socket,
        discovered: IdentityBody?,
        announcement: IdentityBody,
        destination: InetSocketAddress? = null,
        outgoing: Reservation? = null
    ) {
        scope.launch(Dispatchers.IO) {
            var reservation = outgoing
            var peerId = discovered?.deviceId
            var session: LanSession? = null
            var secure: SSLSocket? = null
            val handshakeDone = AtomicBoolean(false)
            val deadline = launch {
                delay(config.handshakeTimeoutMs.toLong())
                if (handshakeDone.compareAndSet(false, true)) {
                    runCatching { secure?.close() }
                    runCatching { socket.close() }
                }
            }
            try {
                sockets.add(socket)
                socket.soTimeout = config.handshakeTimeoutMs
                socket.tcpNoDelay = true
                socket.keepAlive = true
                val plain = if (discovered != null) {
                    socket.connect(requireNotNull(destination), config.handshakeTimeoutMs)
                    ControlHandshake.writeDialIdentity(socket.getOutputStream(), localIdentity, discovered)
                    discovered
                } else {
                    val offered = ControlHandshake.readDialIdentity(socket.getInputStream(), localIdentity)
                    check(offered.deviceType in config.allowedPeerTypes)
                    peerId = offered.deviceId
                    val isLive = synchronized(reservations) { reservations[offered.deviceId]?.live == true }
                    reservation = if (isLive) {
                        if (trust.get(offered.deviceId) == null) return@launch
                        reserveReplacement(offered.deviceId, socket, outgoing = false) ?: return@launch
                    } else {
                        reserve(offered.deviceId, socket, outgoing = false) ?: return@launch
                    }
                    offered
                }

                val trusted = trust.get(plain.deviceId)
                if (reservation?.replacement == true && trusted == null) {
                    return@launch
                }
                val pin = trusted?.certificateDer
                val minVersion = trusted?.lastTrustedProtocolVersion ?: ProtocolConstants.PROTOCOL_VERSION

                val tlsSocket = try {
                    // For the control socket the TCP dialer becomes the TLS server.
                    tls.handshake(socket, client = discovered == null, plain.deviceId, pin)
                } catch (mismatch: PeerCertificateMismatchException) {
                    releaseReservation(peerId, reservation)
                    if (reservation?.replacement != true) {
                        recordCertMismatchBackoff(plain.deviceId)
                        events.certificateMismatch(plain, socket.inetAddress)
                    } else if (reservation.outgoing) {
                        recordTransientBackoff(plain.deviceId)
                    }
                    return@launch
                }
                secure = tlsSocket
                sockets.add(tlsSocket)

                val reader = tlsSocket.getInputStream().buffered()
                val authenticated = ControlHandshake.exchangeIdentity(
                    reader,
                    tlsSocket.getOutputStream(),
                    announcement,
                    plain,
                    minProtocolVersion = minVersion
                )
                if (!handshakeDone.compareAndSet(false, true)) {
                    return@launch
                }
                deadline.cancel()
                val peerPort = discovered?.tcpPort ?: authenticated.tcpPort ?: trusted?.lastPort
                if (!establish(authenticated.deviceId, reservation, tlsSocket.inetAddress, peerPort, tlsSocket)) {
                    return@launch
                }
                tlsSocket.soTimeout = 0
                backoff.remove(authenticated.deviceId)
                if (trusted != null) {
                    trust.updateEndpoint(
                        deviceId = authenticated.deviceId,
                        deviceName = authenticated.deviceName,
                        deviceType = authenticated.deviceType,
                        protocolVersion = authenticated.protocolVersion,
                        address = tlsSocket.inetAddress.hostAddress,
                        port = peerPort
                    )
                }

                val connection = LanSession(authenticated, tlsSocket, tls, initiallyPaired = pin != null)
                session = connection
                events.connected(connection)
                while (isActive && !closed) {
                    val packet = reader.readPacket() ?: break
                    events.received(connection, packet)
                }
            } catch (_: IOException) {
                if (session == null && (reservation?.replacement != true || reservation.outgoing)) {
                    peerId?.let(::recordTransientBackoff)
                }
            } catch (_: IllegalArgumentException) {
                if (session == null && (reservation?.replacement != true || reservation.outgoing)) {
                    peerId?.let(::recordTransientBackoff)
                }
            } catch (_: IllegalStateException) {
                if (session == null && (reservation?.replacement != true || reservation.outgoing)) {
                    peerId?.let(::recordTransientBackoff)
                }
            } finally {
                handshakeDone.set(true)
                deadline.cancel()
                releaseReservation(peerId, reservation)
                if (session != null) {
                    runCatching { session.close() }
                } else {
                    secure?.let { runCatching { it.close() } }
                }
                secure?.let { sockets.remove(it) }
                runCatching { socket.close() }
                sockets.remove(socket)
                capacity.release()
                session?.let { events.disconnected(it) }
            }
        }
    }

    private fun reserve(id: String, socket: Socket, outgoing: Boolean): Reservation? =
        synchronized(reservations) {
            val preferredOutgoing = localIdentity.deviceId < id
            val previous = reservations[id]
            if (previous != null) {
                if (previous.live || previous.outgoing == preferredOutgoing || outgoing != preferredOutgoing) {
                    return@synchronized null
                }
                runCatching { previous.socket.close() }
            }
            Reservation(socket, outgoing, replacement = false).also { reservations[id] = it }
        }

    private fun reserveReplacement(id: String, socket: Socket, outgoing: Boolean): Reservation? =
        synchronized(reservations) {
            val current = reservations[id]
            if (current == null || !current.live) {
                return@synchronized reserve(id, socket, outgoing)
            }
            val pending = replacements.getOrPut(id) { mutableSetOf() }
            if (pending.size >= MAX_PENDING_REPLACEMENTS_PER_PEER) return@synchronized null
            Reservation(socket, outgoing, replacement = true).also { pending.add(it) }
        }

    private fun releaseReservation(id: String?, reservation: Reservation?) {
        if (id == null || reservation == null) return
        synchronized(reservations) {
            if (reservations[id] === reservation) reservations.remove(id)
            replacements[id]?.let { pending ->
                pending.remove(reservation)
                if (pending.isEmpty()) replacements.remove(id)
            }
        }
    }

    private fun establish(
        id: String,
        reservation: Reservation?,
        peerAddress: InetAddress,
        peerPort: Int?,
        secureSocket: SSLSocket
    ): Boolean {
        if (reservation == null) return false
        var superseded: Reservation? = null
        var obsoleteReplacements: List<Reservation> = emptyList()
        val accepted = synchronized(reservations) {
            if (!reservation.replacement) {
                if (reservations[id] !== reservation) return@synchronized false
                reservation.live = true
                reservation.peerAddress = peerAddress
                reservation.peerPort = peerPort
                reservation.secureSocket = secureSocket
                true
            } else {
                val pending = replacements[id]
                if (pending == null || !pending.remove(reservation)) return@synchronized false
                obsoleteReplacements = pending.toList()
                replacements.remove(id)
                superseded = reservations[id]
                reservation.live = true
                reservation.peerAddress = peerAddress
                reservation.peerPort = peerPort
                reservation.secureSocket = secureSocket
                reservations[id] = reservation
                true
            }
        }
        superseded?.let { old ->
            runCatching { old.secureSocket?.close() }
            runCatching { old.socket.close() }
        }
        obsoleteReplacements.forEach { obsolete ->
            runCatching { obsolete.secureSocket?.close() }
            runCatching { obsolete.socket.close() }
        }
        return accepted
    }

    private fun sendBroadcastAnnouncement(udp: DatagramSocket, announcement: IdentityBody) {
        val explicitTargets = config.announcementTargets
        val targets = explicitTargets ?: resolveBroadcastTargets()
        for (target in targets) {
            sendAnnouncementTo(udp, announcement, target)
        }
        if (explicitTargets == null) {
            for (record in trust.all()) {
                val host = record.lastAddress ?: continue
                val isLive = synchronized(reservations) { reservations[record.deviceId]?.live == true }
                if (isLive) continue
                val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: continue
                if (!isUnicastIpv4(addr)) continue
                sendAnnouncementTo(udp, announcement, InetSocketAddress(addr, config.discoveryPort))
            }
        }
    }

    private fun sendAnnouncementTo(
        udp: DatagramSocket,
        announcement: IdentityBody,
        target: InetSocketAddress
    ) {
        val bytes = PacketCodec.encodeLine(ControlHandshake.packet(announcement)).toByteArray(Charsets.UTF_8)
        try {
            udp.send(DatagramPacket(bytes, bytes.size, target))
        } catch (_: IOException) {
            // Transient UDP send errors are retried on the next trigger.
        }
    }

    private fun resolveBroadcastTargets(): List<InetSocketAddress> {
        val result = linkedSetOf<InetAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ifAddr in iface.interfaceAddresses) {
                    val broadcast = ifAddr.broadcast
                    if (broadcast is Inet4Address) {
                        result.add(broadcast)
                    }
                }
            }
        }
        runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { result.add(it) }
        return result.map { InetSocketAddress(it, config.discoveryPort) }
    }

    private fun isUnicastIpv4(addr: InetAddress): Boolean {
        if (addr !is Inet4Address) return false
        if (addr.isAnyLocalAddress || addr.isMulticastAddress) return false
        val raw = addr.address
        if (raw.size == 4 && raw.all { it == 0xFF.toByte() }) return false
        return true
    }

    private fun isBackedOff(deviceId: String): Boolean {
        val state = backoff[deviceId] ?: return false
        return System.currentTimeMillis() < state.nextAttemptMs
    }

    private fun recordTransientBackoff(deviceId: String) {
        backoff.compute(deviceId) { _, existing ->
            if (existing?.certMismatch == true && System.currentTimeMillis() < existing.nextAttemptMs) {
                return@compute existing
            }
            val failures = (existing?.takeUnless { it.certMismatch }?.failures ?: 0) + 1
            val shift = (failures - 1).coerceAtMost(10)
            val delayMs = (config.initialBackoffMs shl shift).coerceAtMost(config.maxBackoffMs)
            BackoffState(
                failures = failures,
                nextAttemptMs = System.currentTimeMillis() + delayMs,
                certMismatch = false
            )
        }
    }

    private fun recordCertMismatchBackoff(deviceId: String) {
        backoff[deviceId] = BackoffState(
            failures = 1,
            nextAttemptMs = System.currentTimeMillis() + config.certMismatchBackoffMs,
            certMismatch = true
        )
    }

    private fun clearTransientBackoff() {
        backoff.entries.removeIf { !it.value.certMismatch }
    }

    override fun close() {
        closed = true
        synchronized(networkChangeLock) {
            networkFollowUpJob?.cancel()
            networkFollowUpJob = null
        }
        announcementChannel.close()
        sockets.close()
    }

    private companion object {
        const val MAX_PENDING_REPLACEMENTS_PER_PEER = 4
    }
}
