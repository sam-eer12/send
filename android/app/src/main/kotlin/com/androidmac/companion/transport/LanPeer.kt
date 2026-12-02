package com.androidmac.companion.transport

import com.androidmac.companion.protocol.ControlHandshake
import com.androidmac.companion.protocol.DeviceType
import com.androidmac.companion.protocol.IdentityBody
import com.androidmac.companion.protocol.KdeConnectPacket
import com.androidmac.companion.protocol.MAX_IDENTITY_BYTES
import com.androidmac.companion.protocol.PacketCodec
import com.androidmac.companion.protocol.PeerTls
import com.androidmac.companion.protocol.ProtocolConstants
import com.androidmac.companion.protocol.readPacket
import com.androidmac.companion.protocol.writePacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.Semaphore
import javax.net.ssl.SSLSocket

internal val peerPorts = ProtocolConstants.TCP_PORT_MIN..ProtocolConstants.TCP_PORT_MAX
internal const val HANDSHAKE_TIMEOUT_MS = 5_000

internal fun bindPeerPort(): ServerSocket {
    for (port in peerPorts) {
        val listener = ServerSocket()
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress(port))
            return listener
        } catch (failure: IOException) {
            listener.close()
            if (failure !is java.net.BindException) throw failure
        }
    }
    throw IOException("No free companion port")
}

internal class SocketGroup : Closeable {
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

internal class LanSession(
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

internal class LanPeer(
    private val scope: CoroutineScope,
    private val tls: PeerTls,
    private val trust: TrustedPeers,
    deviceId: String,
    deviceName: String,
    private val events: Events
) : Closeable {
    interface Events {
        fun discovered(identity: IdentityBody, address: InetAddress, paired: Boolean)
        fun connected(session: LanSession)
        fun received(session: LanSession, packet: KdeConnectPacket)
        fun disconnected(session: LanSession)
        fun failed()
    }

    private data class Reservation(val socket: Socket, val outgoing: Boolean, var live: Boolean = false)

    private val identity = IdentityBody(
        deviceId, deviceName, DeviceType.PHONE,
        incomingCapabilities = ProtocolConstants.defaultIncomingCapabilities,
        outgoingCapabilities = ProtocolConstants.defaultOutgoingCapabilities
    )
    private val sockets = SocketGroup()
    private val reservations = mutableMapOf<String, Reservation>()
    private val capacity = Semaphore(16)

    fun start() {
        scope.launch(Dispatchers.IO) {
            try {
                val listener = bindPeerPort()
                sockets.add(listener)
                val udp = DatagramSocket(null)
                sockets.add(udp)
                udp.reuseAddress = true
                udp.broadcast = true
                udp.bind(InetSocketAddress(ProtocolConstants.DISCOVERY_UDP_PORT))
                val announcement = identity.copy(tcpPort = listener.localPort)
                launch { runListener { acceptConnections(listener, announcement) } }
                launch { runListener { listenForPeers(udp, announcement) } }
                val bytes = PacketCodec.encodeLine(ControlHandshake.packet(announcement)).toByteArray(Charsets.UTF_8)
                val broadcast = InetAddress.getByName("255.255.255.255")
                while (isActive) {
                    try {
                        udp.send(DatagramPacket(bytes, bytes.size, broadcast, ProtocolConstants.DISCOVERY_UDP_PORT))
                    } catch (_: IOException) {
                        if (udp.isClosed) break
                    }
                    delay(5_000)
                }
            } catch (failure: IOException) {
                if (isActive) events.failed()
            } catch (failure: SecurityException) {
                if (isActive) events.failed()
            } finally {
                close()
            }
        }
    }

    private fun runListener(listen: () -> Unit) {
        try {
            listen()
        } catch (_: IOException) {
            if (!closed) {
                events.failed()
                close()
            }
        } catch (_: SecurityException) {
            if (!closed) {
                events.failed()
                close()
            }
        }
    }

    private fun acceptConnections(listener: ServerSocket, announcement: IdentityBody) {
        while (!listener.isClosed) {
            val socket = listener.accept()
            if (capacity.tryAcquire()) {
                serve(socket, null, announcement)
            } else {
                socket.close()
            }
        }
    }

    private fun listenForPeers(udp: DatagramSocket, announcement: IdentityBody) {
        val buffer = ByteArray(MAX_IDENTITY_BYTES + 2)
        while (!udp.isClosed) {
            val frame = DatagramPacket(buffer, buffer.size)
            udp.receive(frame)
            if (frame.length > MAX_IDENTITY_BYTES + 1) continue
            val peer = runCatching {
                val packet = PacketCodec.decode(String(buffer, 0, frame.length, Charsets.UTF_8))
                PacketCodec.decodeIdentity(packet)
            }.getOrNull() ?: continue
            val port = peer.tcpPort?.takeIf { it in peerPorts } ?: continue
            if (peer.deviceId == identity.deviceId) continue
            if (peer.deviceType != DeviceType.DESKTOP && peer.deviceType != DeviceType.LAPTOP) continue
            events.discovered(peer, frame.address, trust.certificate(peer.deviceId) != null)
            if (!capacity.tryAcquire()) continue
            val socket = Socket()
            val reservation = reserve(peer.deviceId, socket, outgoing = true)
            if (reservation == null) {
                socket.close()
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
            val deadline = launch {
                delay(HANDSHAKE_TIMEOUT_MS.toLong())
                runCatching { socket.close() }
            }
            try {
                sockets.add(socket)
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                socket.tcpNoDelay = true
                val plain = if (discovered != null) {
                    socket.connect(requireNotNull(destination), HANDSHAKE_TIMEOUT_MS)
                    ControlHandshake.writeDialIdentity(socket.getOutputStream(), identity, discovered)
                    discovered
                } else {
                    val offered = ControlHandshake.readDialIdentity(socket.getInputStream(), identity)
                    check(offered.deviceType == DeviceType.DESKTOP || offered.deviceType == DeviceType.LAPTOP)
                    peerId = offered.deviceId
                    reservation = reserve(offered.deviceId, socket, outgoing = false) ?: return@launch
                    offered
                }

                val pin = trust.certificate(plain.deviceId)
                // For the control socket the TCP dialer becomes the TLS server.
                val secure = tls.handshake(socket, client = discovered == null, plain.deviceId, pin)
                val reader = secure.getInputStream().buffered()
                val authenticated = ControlHandshake.exchangeIdentity(reader, secure.getOutputStream(), announcement, plain)
                if (!establish(authenticated.deviceId, reservation)) return@launch
                deadline.cancel()
                secure.soTimeout = 0

                val connection = LanSession(authenticated, secure, tls, initiallyPaired = pin != null)
                session = connection
                events.connected(connection)
                while (isActive) {
                    val packet = reader.readPacket() ?: break
                    events.received(connection, packet)
                }
            } catch (_: IOException) {
                // The next discovery announcement permits another connection attempt.
            } catch (_: IllegalArgumentException) {
                // A malformed identity or packet ends only this connection.
            } catch (_: IllegalStateException) {
                // Failed identity checks end only this connection.
            } finally {
                deadline.cancel()
                session?.let {
                    runCatching { it.close() }
                    events.disconnected(it)
                }
                runCatching { socket.close() }
                sockets.remove(socket)
                synchronized(reservations) {
                    if (reservations[peerId] === reservation && peerId != null) reservations.remove(peerId)
                }
                capacity.release()
            }
        }
    }

    private fun reserve(id: String, socket: Socket, outgoing: Boolean): Reservation? =
        synchronized(reservations) {
            val preferredOutgoing = identity.deviceId < id
            val previous = reservations[id]
            if (previous != null) {
                if (previous.live || previous.outgoing == preferredOutgoing || outgoing != preferredOutgoing) {
                    return@synchronized null
                }
                runCatching { previous.socket.close() }
            }
            Reservation(socket, outgoing).also { reservations[id] = it }
        }

    private fun establish(id: String, reservation: Reservation?): Boolean = synchronized(reservations) {
        if (reservation == null || reservations[id] !== reservation) return@synchronized false
        reservation.live = true
        true
    }

    @Volatile private var closed = false

    override fun close() {
        closed = true
        sockets.close()
    }
}
