package com.androidmac.companion.transport

import android.util.Log
import com.androidmac.companion.protocol.DeviceType
import com.androidmac.companion.protocol.IdentityBody
import com.androidmac.companion.protocol.PacketCodec
import com.androidmac.companion.protocol.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class LanDiscoveryClient(
    private val localDeviceId: String,
    private val localDeviceName: String,
    private val onPeerDiscovered: (IdentityBody, String) -> Unit
) {
    private var listenJob: Job? = null
    private var announceJob: Job? = null
    private var socket: DatagramSocket? = null

    fun start(scope: CoroutineScope) {
        stop()
        listenJob = scope.launch(Dispatchers.IO) {
            try {
                val udpSocket = DatagramSocket(ProtocolConstants.DISCOVERY_UDP_PORT).apply {
                    broadcast = true
                    reuseAddress = true
                }
                socket = udpSocket
                val buffer = ByteArray(16 * 1024)
                while (isActive) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    udpSocket.receive(packet)
                    val payload = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val hostAddress = packet.address?.hostAddress ?: continue
                    runCatching {
                        val decoded = PacketCodec.decode(payload)
                        if (decoded.type == ProtocolConstants.TYPE_IDENTITY) {
                            val identity: IdentityBody = PacketCodec.decodeBody(decoded)
                            if (identity.deviceId != localDeviceId) {
                                onPeerDiscovered(identity, hostAddress)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "UDP discovery listener ended: ${e.javaClass.simpleName}")
            }
        }

        announceJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                sendIdentityBroadcast()
                delay(ANNOUNCE_INTERVAL_MS)
            }
        }
    }

    fun sendIdentityBroadcast() {
        runCatching {
            val identity = IdentityBody(
                deviceId = localDeviceId,
                deviceName = localDeviceName,
                deviceType = DeviceType.PHONE,
                protocolVersion = ProtocolConstants.PROTOCOL_VERSION,
                tcpPort = ProtocolConstants.TCP_PORT_MIN,
                incomingCapabilities = ProtocolConstants.defaultIncomingCapabilities,
                outgoingCapabilities = ProtocolConstants.defaultOutgoingCapabilities
            )
            val packet = PacketCodec.buildPacket(
                id = System.currentTimeMillis(),
                type = ProtocolConstants.TYPE_IDENTITY,
                body = identity
            )
            val bytes = PacketCodec.encodeLine(packet).toByteArray(Charsets.UTF_8)
            val broadcastAddr = InetAddress.getByName("255.255.255.255")
            DatagramSocket().use { sender ->
                sender.broadcast = true
                sender.send(DatagramPacket(bytes, bytes.size, broadcastAddr, ProtocolConstants.DISCOVERY_UDP_PORT))
            }
        }
    }

    fun stop() {
        announceJob?.cancel()
        listenJob?.cancel()
        socket?.close()
        socket = null
    }

    companion object {
        private const val TAG = "LanDiscoveryClient"
        private const val ANNOUNCE_INTERVAL_MS = 15_000L
    }
}
