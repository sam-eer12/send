package com.androidmac.companion.service

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.androidmac.companion.CompanionStateRepository
import com.androidmac.companion.PendingPairingPrompt
import com.androidmac.companion.ServiceConnectionState
import com.androidmac.companion.platform.ClipboardAdapter
import com.androidmac.companion.protocol.BatteryBody
import com.androidmac.companion.protocol.ClipboardBody
import com.androidmac.companion.protocol.ClipboardConnectBody
import com.androidmac.companion.protocol.DeviceType
import com.androidmac.companion.protocol.IdentityBody
import com.androidmac.companion.protocol.KdeConnectPacket
import com.androidmac.companion.protocol.LanConfig
import com.androidmac.companion.protocol.LanSession
import com.androidmac.companion.protocol.LanTransport
import com.androidmac.companion.protocol.NotificationBody
import com.androidmac.companion.protocol.NotificationReplyBody
import com.androidmac.companion.protocol.NotificationRequestBody
import com.androidmac.companion.protocol.PacketCodec
import com.androidmac.companion.protocol.PairBody
import com.androidmac.companion.protocol.PeerTls
import com.androidmac.companion.protocol.ProtocolConstants
import com.androidmac.companion.protocol.ShareRequestBody
import com.androidmac.companion.protocol.TelephonyBody
import com.androidmac.companion.protocol.TrustedPeerRecord
import com.androidmac.companion.protocol.nextPacketId
import com.androidmac.companion.protocol.pairingCode
import com.androidmac.companion.transport.AndroidIdentity
import com.androidmac.companion.transport.FileTransfers
import com.androidmac.companion.transport.TrustedPeers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

internal class CompanionBackend(
    private val context: Context,
    private val repo: CompanionStateRepository,
    private val scope: CoroutineScope,
    private val onFailure: () -> Unit
) : LanTransport.Events, Closeable {
    private class Connection(val session: LanSession) {
        var pairing: PairAttempt? = null
        val delivered = mutableMapOf<String, String?>()
    }

    private data class PairAttempt(val incoming: Boolean, val expiresAt: Long, val timer: Job)

    private val trust = TrustedPeers(context)
    private val local = repo.state.value
    private val connections = ConcurrentHashMap<String, Connection>()
    private val transfers = FileTransfers(context, repo, scope)
    @Volatile private var peer: LanTransport? = null
    @Volatile private var closed = false
    @Volatile private var lastRemoteClipboard: String? = null
    @Volatile private var callState: TelephonyBody? = null

    fun start() {
        scope.launch(Dispatchers.IO) {
            try {
                repo.restoreTrustedPeers(trust.all())
                val tls = PeerTls(AndroidIdentity.load(local.localDeviceId))
                val identity = IdentityBody(
                    deviceId = local.localDeviceId,
                    deviceName = local.localDeviceName,
                    deviceType = DeviceType.PHONE,
                    incomingCapabilities = ProtocolConstants.defaultIncomingCapabilities,
                    outgoingCapabilities = ProtocolConstants.defaultOutgoingCapabilities
                )
                val transport = LanTransport(scope, tls, trust, identity, this@CompanionBackend, LanConfig())
                synchronized(this@CompanionBackend) {
                    if (closed) return@launch
                    peer = transport
                    transport.start()
                }
            } catch (_: java.security.GeneralSecurityException) {
                failed()
            } catch (_: IOException) {
                failed()
            } catch (_: IllegalStateException) {
                failed()
            } catch (_: java.security.ProviderException) {
                failed()
            }
        }
    }

    fun refreshDiscovery() {
        peer?.announceNow()
    }

    fun connectByAddress(host: String) {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return
        val activePeer = peer
        if (activePeer == null) {
            repo.setPendingShareSummary("Start the local link to connect by address.")
            return
        }
        scope.launch(Dispatchers.IO) {
            if (closed) return@launch
            repo.setPendingShareSummary("Connecting to $trimmed…")
            val ok = activePeer.announceTo(trimmed)
            repo.setPendingShareSummary(
                if (ok) "Sent discovery request to $trimmed."
                else "Could not resolve an IPv4 address for $trimmed."
            )
        }
    }

    fun onNetworkChanged() {
        peer?.onNetworkChanged()
    }

    fun onNetworkLost() {
        peer?.onNetworkLost()
    }

    fun requestPairing(id: String) = command("Pairing request failed.") {
        val connection = connections[id] ?: throw IOException("Waiting for the Mac to connect")
        synchronized(connection) {
            if (connection.session.paired || connection.pairing != null) return@synchronized
            val timestamp = System.currentTimeMillis() / 1000
            sendPair(connection.session, true, timestamp)
            beginPairing(connection, timestamp, incoming = false)
        }
    }

    fun answerPairing(id: String, accept: Boolean) = command("Could not update pairing.") {
        val connection = connections[id] ?: return@command
        synchronized(connection) {
            val pair = connection.pairing ?: return@synchronized
            if (!accept || SystemClock.elapsedRealtime() >= pair.expiresAt) {
                clearPairing(connection)
                sendPair(connection.session, false)
            } else if (pair.incoming) {
                val session = connection.session
                trust.remember(buildTrustedRecord(session))
                try {
                    sendPair(session, true)
                } catch (failure: IOException) {
                    trust.forget(id)
                    clearPairing(connection)
                    throw failure
                }
                paired(connection)
            }
        }
    }

    fun unpair(id: String) = command("Could not remove pairing.") {
        val connection = connections[id]
        if (connection == null) {
            trust.forget(id)
            repo.markPaired(id, false)
            peer?.resetBackoff(id)
            peer?.announceNow()
            return@command
        }
        synchronized(connection) {
            removeTrust(connection)
            sendPair(connection.session, false)
        }
        peer?.resetBackoff(id)
        peer?.announceNow()
    }

    fun updateBattery(battery: BatteryBody) {
        if (repo.state.value.battery == battery) return
        repo.updateBattery(battery)
        broadcast(ProtocolConstants.TYPE_BATTERY, battery)
    }

    fun sendClipboard(text: String, explicitShare: Boolean = false, targetPeerId: String? = null): Boolean {
        val connection = destination(ProtocolConstants.TYPE_CLIPBOARD, targetPeerId) ?: return false
        if (!explicitShare && text == lastRemoteClipboard) {
            repo.setPendingShareSummary("This text already came from the Mac.")
            return true
        }
        if (text.toByteArray(Charsets.UTF_8).size > 32 * 1024) {
            repo.setPendingShareSummary("Clipboard text is too large to send.")
            return true
        }
        command("Could not send clipboard.") {
            synchronized(connection) {
                send(connection.session, ProtocolConstants.TYPE_CLIPBOARD, ClipboardBody(text))
            }
            repo.setPendingShareSummary("Clipboard sent to ${connection.session.identity.deviceName}.")
        }
        return true
    }

    fun sendFiles(uris: List<Uri>, targetPeerId: String? = null): Boolean {
        val connection = destination(ProtocolConstants.TYPE_SHARE_REQUEST, targetPeerId) ?: return false
        return transfers.send(connection.session, uris)
    }

    fun answerTransfer(id: String, accept: Boolean) = transfers.decide(id, accept)

    fun cancelTransfer(id: String) = transfers.cancel(id)

    fun ringing(active: Boolean) {
        val current = callState
        if ((current != null) == active) return
        val event = TelephonyBody(event = "ringing", isCancel = !active)
        callState = event.takeIf { active }
        broadcast(ProtocolConstants.TYPE_TELEPHONY, event)
    }

    fun missedCall() {
        broadcast(ProtocolConstants.TYPE_TELEPHONY, TelephonyBody(event = "missedCall"))
    }

    fun notificationChanged(id: String) = command(null) {
        val item = CompanionNotificationListener.notification(id)
        for (connection in connections.values) {
            synchronized(connection) { sendNotification(connection, id, item) }
        }
    }

    fun refreshNotifications() = command(null) {
        for (connection in connections.values) {
            synchronized(connection) { syncNotifications(connection) }
        }
    }

    override fun discovered(identity: IdentityBody, address: InetAddress, paired: Boolean) {
        if (!closed && isDesktop(identity)) repo.upsertDiscoveredPeer(identity, address.hostAddress.orEmpty(), paired)
    }

    override fun connected(session: LanSession) {
        if (closed || !isDesktop(session.identity)) {
            session.close()
            return
        }
        val connection = Connection(session)
        val previous = connections.put(session.id, connection)
        if (previous != null && previous.session !== session) {
            synchronized(previous) {
                clearPairing(previous)
                transfers.detach(previous.session)
            }
            runCatching { previous.session.close() }
        }
        repo.upsertDiscoveredPeer(session.identity, session.address.hostAddress.orEmpty(), session.paired, authenticated = true)
        updateServiceState()
        synchronized(connection) {
            if (session.paired) publishStatus(connection)
        }
    }

    override fun certificateMismatch(identity: IdentityBody, address: InetAddress) {
        if (!closed && isDesktop(identity)) {
            repo.markCertificateMismatch(identity, address.hostAddress.orEmpty())
            repo.setPendingShareSummary(
                "Security check failed for ${identity.deviceName}. Unpair and pair again."
            )
        }
    }

    override fun received(session: LanSession, packet: KdeConnectPacket) {
        val connection = connections[session.id]?.takeIf { it.session === session } ?: return
        synchronized(connection) {
            if (packet.type == ProtocolConstants.TYPE_PAIR) {
                receivePairing(connection, PacketCodec.decodeBody(packet))
                return
            }
            if (!session.paired) return
            if (packet.type != ProtocolConstants.TYPE_BATTERY && packet.type !in session.identity.outgoingCapabilities) return
            when (packet.type) {
                ProtocolConstants.TYPE_BATTERY -> receivePeerBattery(session.id, PacketCodec.decodeBody<BatteryBody>(packet))
                ProtocolConstants.TYPE_CLIPBOARD -> receiveClipboard(PacketCodec.decodeBody<ClipboardBody>(packet).content)
                ProtocolConstants.TYPE_CLIPBOARD_CONNECT ->
                    receiveClipboard(PacketCodec.decodeBody<ClipboardConnectBody>(packet).content)
                ProtocolConstants.TYPE_SHARE_REQUEST ->
                    transfers.offer(session, packet, PacketCodec.decodeBody<ShareRequestBody>(packet))
                ProtocolConstants.TYPE_NOTIFICATION_REQUEST ->
                    receiveNotificationRequest(connection, PacketCodec.decodeBody(packet))
                ProtocolConstants.TYPE_NOTIFICATION_REPLY ->
                    receiveReply(connection, PacketCodec.decodeBody(packet))
            }
        }
    }

    override fun disconnected(session: LanSession) {
        val connection = connections[session.id]?.takeIf { it.session === session } ?: return
        synchronized(connection) {
            clearPairing(connection)
            transfers.detach(session)
            repo.disconnect(session.id)
            connections.remove(session.id, connection)
        }
        if (!closed) updateServiceState()
    }

    override fun failed() {
        if (!closed) onFailure()
    }

    override fun close() {
        synchronized(this) {
            closed = true
            peer?.close()
            peer = null
        }
        for (connection in connections.values) {
            transfers.detach(connection.session)
            runCatching { connection.session.close() }
        }
    }

    private fun receivePairing(connection: Connection, body: PairBody) {
        val session = connection.session
        if (!body.pair) {
            removeTrust(connection)
            return
        }
        if (session.paired) return
        val attempt = connection.pairing
        if (attempt != null) {
            if (!attempt.incoming && body.timestamp == null && SystemClock.elapsedRealtime() < attempt.expiresAt) {
                trust.remember(buildTrustedRecord(session))
                paired(connection)
            }
            return
        }
        val timestamp = body.timestamp ?: return
        val now = System.currentTimeMillis() / 1000
        if (timestamp in (now - 1800)..(now + 1800)) beginPairing(connection, timestamp, incoming = true)
    }

    private fun beginPairing(connection: Connection, timestamp: Long, incoming: Boolean) {
        val session = connection.session
        val expires = SystemClock.elapsedRealtime() + PAIR_TIMEOUT_MS
        val timer = scope.launch(Dispatchers.IO) {
            delay(PAIR_TIMEOUT_MS)
            synchronized(connection) {
                if (connection.pairing?.expiresAt == expires) {
                    connection.pairing = null
                    repo.clearPairing(session.id)
                    runCatching { sendPair(session, false) }
                }
            }
        }
        connection.pairing = PairAttempt(incoming, expires, timer)
        repo.setPendingPairing(PendingPairingPrompt(
            session.id, session.identity.deviceName,
            pairingCode(session.localPublicKey, session.certificate.publicKey.encoded, timestamp), incoming
        ))
    }

    private fun clearPairing(connection: Connection) {
        connection.pairing?.timer?.cancel()
        connection.pairing = null
        repo.clearPairing(connection.session.id)
    }

    private fun paired(connection: Connection) {
        clearPairing(connection)
        connection.session.setPaired(true)
        repo.markPaired(connection.session.id, true)
        updateServiceState()
        publishStatus(connection)
    }

    private fun removeTrust(connection: Connection) {
        val session = connection.session
        trust.forget(session.id)
        clearPairing(connection)
        transfers.detach(session)
        session.setPaired(false)
        connection.delivered.clear()
        repo.markPaired(session.id, false)
        updateServiceState()
    }

    private fun publishStatus(connection: Connection) {
        val session = connection.session
        val battery = repo.state.value.battery
        if (battery.currentCharge >= 0) sendIfSupported(session, ProtocolConstants.TYPE_BATTERY, battery)
        callState?.let { sendIfSupported(session, ProtocolConstants.TYPE_TELEPHONY, it) }
        syncNotifications(connection)
    }

    private fun receivePeerBattery(deviceId: String, battery: BatteryBody) {
        if (battery.currentCharge < 0) return
        repo.updatePeerBattery(deviceId, battery)
    }

    private fun receiveClipboard(text: String) {
        if (text.isEmpty() || text.toByteArray(Charsets.UTF_8).size > 32 * 1024) return
        lastRemoteClipboard = text
        ClipboardAdapter.writeClipboardText(context, text)
    }

    private fun receiveNotificationRequest(connection: Connection, request: NotificationRequestBody) {
        if (request.request) syncNotifications(connection, resend = true)
        request.cancel?.let { id ->
            if (connection.delivered.containsKey(id)) CompanionNotificationListener.dismiss(id)
        }
    }

    private fun receiveReply(connection: Connection, reply: NotificationReplyBody) {
        if (reply.message.isBlank() || reply.message.length > 4096) return
        val entry = connection.delivered.entries.firstOrNull { it.value == reply.requestReplyId } ?: return
        val item = CompanionNotificationListener.notification(entry.key) ?: return
        if (!isAllowed(item) || item.body.requestReplyId != reply.requestReplyId) return
        connection.delivered[entry.key] = null
        CompanionNotificationListener.reply(context, item, reply.message)
    }

    private fun syncNotifications(connection: Connection, resend: Boolean = false) {
        val snapshot = CompanionNotificationListener.snapshot()
        val ids = connection.delivered.keys.toSet() + snapshot.keys
        for (id in ids) {
            if (resend || !connection.delivered.containsKey(id) || snapshot[id]?.let(::isAllowed) != true) {
                sendNotification(connection, id, snapshot[id], silent = resend)
            }
        }
    }

    private fun sendNotification(
        connection: Connection, id: String, item: MirrorNotification?, silent: Boolean = false
    ) {
        val session = connection.session
        if (!session.canSend(ProtocolConstants.TYPE_NOTIFICATION)) return
        if (item != null && isAllowed(item)) {
            val body = item.body.copy(silent = silent || item.body.silent)
            send(session, ProtocolConstants.TYPE_NOTIFICATION, body)
            connection.delivered[id] = body.requestReplyId
        } else if (connection.delivered.containsKey(id)) {
            send(session, ProtocolConstants.TYPE_NOTIFICATION, NotificationBody(id, isCancel = true))
            connection.delivered.remove(id)
        }
    }

    private fun isAllowed(item: MirrorNotification): Boolean =
        item.packageName in repo.state.value.allowedNotificationPackages

    private fun destination(type: String, preferredPeerId: String? = null): Connection? {
        val selected = preferredPeerId ?: repo.state.value.selectedPeerId
        val available = connections.values.filter { it.session.canSend(type) }
        val target = if (selected == null) available.singleOrNull() else available.firstOrNull { it.session.id == selected }
        if (target == null) {
            repo.setPendingShareSummary(
                if (available.size > 1) "Choose a Mac to send to."
                else "Connect a paired Mac that supports this feature."
            )
        }
        return target
    }

    private fun updateServiceState() {
        if (connections.values.any { it.session.paired }) {
            repo.setServiceState(ServiceConnectionState.Connected, "Connected to a paired Mac")
        } else {
            repo.setServiceState(ServiceConnectionState.Discovering, "Looking for Macs on local Wi-Fi")
        }
    }

    private fun sendPair(session: LanSession, pair: Boolean, timestamp: Long? = null) {
        session.send(PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_PAIR, PairBody(pair, timestamp)))
    }

    private inline fun <reified T> send(session: LanSession, type: String, body: T) {
        if (!session.canSend(type)) throw IOException("Peer cannot receive this packet")
        session.send(PacketCodec.buildPacket(nextPacketId(), type, body))
    }

    private inline fun <reified T> sendIfSupported(session: LanSession, type: String, body: T) {
        if (session.canSend(type)) send(session, type, body)
    }

    private inline fun <reified T> broadcast(type: String, body: T) = command(null) {
        for (connection in connections.values) {
            synchronized(connection) {
                try {
                    sendIfSupported(connection.session, type, body)
                } catch (_: IOException) {
                    runCatching { connection.session.close() }
                }
            }
        }
    }

    private fun command(error: String?, work: () -> Unit) = scope.launch(Dispatchers.IO) {
        if (closed) return@launch
        try {
            work()
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: IOException) {
            if (error != null) repo.setPendingShareSummary(error)
        }
    }

    private fun buildTrustedRecord(session: LanSession): TrustedPeerRecord {
        val knownPort = session.identity.tcpPort
            ?: repo.state.value.peers.firstOrNull { it.deviceId == session.id }?.tcpPort
        return TrustedPeerRecord(
            deviceId = session.id,
            certificateDer = session.certificate.encoded,
            deviceName = session.identity.deviceName,
            deviceType = session.identity.deviceType,
            lastTrustedProtocolVersion = session.identity.protocolVersion,
            lastAddress = session.address.hostAddress,
            lastPort = knownPort
        )
    }

    private fun isDesktop(identity: IdentityBody): Boolean =
        identity.deviceType == DeviceType.DESKTOP ||
            identity.deviceType == DeviceType.LAPTOP

    private companion object {
        const val PAIR_TIMEOUT_MS = 30_000L
    }
}
