package com.androidmac.companion.transport

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.androidmac.companion.CompanionStateRepository
import com.androidmac.companion.FileTransferState
import com.androidmac.companion.ReceivedFileRecord
import com.androidmac.companion.TransferDirection
import com.androidmac.companion.TransferStatus
import com.androidmac.companion.platform.ShareTransferAdapter
import com.androidmac.companion.protocol.HANDSHAKE_TIMEOUT_MS
import com.androidmac.companion.protocol.KdeConnectPacket
import com.androidmac.companion.protocol.LanSession
import com.androidmac.companion.protocol.PEER_PORTS
import com.androidmac.companion.protocol.PacketCodec
import com.androidmac.companion.protocol.ProtocolConstants.TYPE_SHARE_REQUEST
import com.androidmac.companion.protocol.ShareRequestBody
import com.androidmac.companion.protocol.SocketGroup
import com.androidmac.companion.protocol.bindPeerPort
import com.androidmac.companion.protocol.nextPacketId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

internal class FileTransfers(
    private val context: Context,
    private val repo: CompanionStateRepository,
    private val scope: CoroutineScope
) {
    private class Transfer(val session: LanSession, val state: FileTransferState) {
        val sockets = SocketGroup()
        val decision = CompletableDeferred<Boolean>()
        @Volatile var cancelled = false

        fun cancel() {
            cancelled = true
            decision.complete(false)
            sockets.close()
        }
    }

    private val active = ConcurrentHashMap<String, Transfer>()
    private val slots = Semaphore(8)
    private val sending = Semaphore(1)

    fun send(session: LanSession, uris: List<Uri>): Boolean {
        if (!sending.tryAcquire()) {
            repo.setPendingShareSummary("A file batch is already sending.")
            return false
        }
        repo.setPendingShareSummary("Sending to ${session.identity.deviceName}…")
        scope.launch(Dispatchers.IO) {
            try {
                for (uri in uris) {
                    ensureActive()
                    if (!session.canSend(TYPE_SHARE_REQUEST)) break
                    val file = runCatching { ShareTransferAdapter.inspectOutgoingUri(context, uri) }.getOrNull()
                    if (file == null) {
                        repo.setPendingShareSummary("Could not open a selected file.")
                        continue
                    }
                    val mime = ShareTransferAdapter.inferMimeType(file.displayName)
                    val transfer = register(
                        session = session,
                        name = file.displayName,
                        size = file.sizeBytes,
                        status = TransferStatus.Sending,
                        direction = TransferDirection.Outgoing,
                        mimeType = mime
                    ) ?: break
                    runTransfer(transfer) { progress ->
                        val source = ShareTransferAdapter.openInputStream(context, file.uri)
                            ?: throw IOException("Could not open selected file")
                        track(transfer, source) { input ->
                            if (file.sizeBytes >= 0) {
                                upload(transfer, input, file.sizeBytes, progress)
                            } else {
                                withStagedFile(input, transfer) { staged ->
                                    staged.inputStream().use { upload(transfer, it, staged.length(), progress) }
                                }
                            }
                        }
                    }
                }
            } finally {
                sending.release()
            }
        }
        return true
    }

    fun offer(session: LanSession, packet: KdeConnectPacket, body: ShareRequestBody) {
        val name = body.filename ?: return
        val port = packet.payloadTransferInfo?.port?.takeIf { it in PEER_PORTS } ?: return
        val size = packet.payloadSize?.takeIf { it >= 0 } ?: return
        val safeName = ShareTransferAdapter.sanitizeFilename(name)
        val mime = ShareTransferAdapter.inferMimeType(safeName)
        val autoAccept = repo.state.value.autoAcceptFromPaired && session.paired
        val transfer = register(
            session = session,
            name = safeName,
            size = size,
            status = if (autoAccept) TransferStatus.Receiving else TransferStatus.Offered,
            direction = TransferDirection.Incoming,
            mimeType = mime
        ) ?: return
        if (autoAccept) {
            transfer.decision.complete(true)
        }
        scope.launch(Dispatchers.IO) {
            runTransfer(transfer) { progress ->
                val accepted = withTimeoutOrNull(OFFER_TIMEOUT_MS) { transfer.decision.await() } ?: false
                if (!accepted) {
                    transfer.cancel()
                    return@runTransfer
                }
                progress(0, size, TransferStatus.Receiving, null)
                val savedUri = download(transfer, port, size, mime, progress)
                repo.addReceivedFile(
                    ReceivedFileRecord(
                        id = transfer.state.id,
                        fileName = safeName,
                        mimeType = mime,
                        contentUri = savedUri.toString(),
                        sizeBytes = size,
                        senderDeviceId = session.id,
                        senderDeviceName = session.identity.deviceName,
                        receivedAtMs = System.currentTimeMillis()
                    )
                )
                progress(size, size, TransferStatus.Receiving, savedUri.toString())
            }
        }
    }

    fun decide(id: String, accept: Boolean) {
        active[id]?.decision?.complete(accept)
    }

    fun cancel(id: String) {
        active[id]?.cancel()
    }

    fun detach(session: LanSession) {
        active.values.filter { it.session === session }.forEach { it.cancel() }
    }

    private fun register(
        session: LanSession,
        name: String,
        size: Long,
        status: TransferStatus,
        direction: TransferDirection,
        mimeType: String
    ): Transfer? {
        if (!slots.tryAcquire()) {
            repo.setPendingShareSummary("Too many transfers are active.")
            return null
        }
        val state = FileTransferState(
            id = UUID.randomUUID().toString(),
            name = name,
            size = size,
            status = status,
            peerDeviceId = session.id,
            peerDeviceName = session.identity.deviceName,
            direction = direction,
            mimeType = mimeType
        )
        val transfer = Transfer(session, state)
        active[state.id] = transfer
        repo.updateTransfer(state)
        return transfer
    }

    private suspend fun runTransfer(
        transfer: Transfer,
        work: suspend ((Long, Long, TransferStatus, String?) -> Unit) -> Unit
    ) {
        var snapshot = transfer.state
        var lastUpdate = 0L
        try {
            work { copied, size, status, savedUri ->
                snapshot = snapshot.copy(
                    transferred = copied,
                    size = size,
                    status = status,
                    savedUri = savedUri ?: snapshot.savedUri
                )
                val now = SystemClock.elapsedRealtime()
                if (copied == 0L || savedUri != null || now - lastUpdate >= 250) {
                    lastUpdate = now
                    repo.updateTransfer(snapshot)
                }
            }
            snapshot = snapshot.copy(status = if (transfer.cancelled) TransferStatus.Cancelled else TransferStatus.Completed)
            if (snapshot.status == TransferStatus.Completed && snapshot.direction == TransferDirection.Outgoing) {
                repo.setPendingShareSummary("Sent ${snapshot.name} to ${snapshot.peerDeviceName}.")
            }
        } catch (failure: CancellationException) {
            snapshot = snapshot.copy(status = TransferStatus.Cancelled)
            throw failure
        } catch (_: Exception) {
            snapshot = snapshot.copy(status = if (transfer.cancelled) TransferStatus.Cancelled else TransferStatus.Failed)
        } finally {
            transfer.sockets.close()
            active.remove(snapshot.id)
            slots.release()
            repo.updateTransfer(snapshot)
        }
    }

    private fun upload(
        transfer: Transfer,
        source: InputStream,
        size: Long,
        progress: (Long, Long, TransferStatus, String?) -> Unit
    ) {
        val session = transfer.session
        track(transfer, bindPeerPort()) { listener ->
            val packet = PacketCodec.buildPacket(
                nextPacketId(), TYPE_SHARE_REQUEST, ShareRequestBody(filename = transfer.state.name),
                size, listener.localPort
            )
            if (!session.canSend(TYPE_SHARE_REQUEST)) throw IOException("Pairing is no longer active")
            session.send(packet)
            progress(0, size, TransferStatus.Sending, null)
            acceptPayload(transfer, listener) { socket ->
                copyExact(source, socket.getOutputStream(), size) { copied ->
                    progress(copied, size, TransferStatus.Sending, null)
                }
            }
        }
    }

    private fun acceptPayload(
        transfer: Transfer,
        listener: java.net.ServerSocket,
        receive: (SSLSocket) -> Unit
    ) {
        val deadline = SystemClock.elapsedRealtime() + PAYLOAD_TIMEOUT_MS
        while (true) {
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtMost(HANDSHAKE_TIMEOUT_MS.toLong())
            if (remaining <= 0) throw IOException("Peer did not open the transfer")
            listener.soTimeout = (deadline - SystemClock.elapsedRealtime()).toInt().coerceAtLeast(1)
            val success = track(transfer, listener.accept()) { client ->
                if (client.inetAddress != transfer.session.address) return@track false
                client.soTimeout = remaining.toInt()
                client.tcpNoDelay = true
                client.keepAlive = true
                val payload = try {
                    transfer.session.securePayload(client, client = false)
                } catch (_: SSLException) {
                    return@track false
                }
                payload.use(receive)
                true
            }
            if (success) return
        }
    }

    private fun download(
        transfer: Transfer,
        port: Int,
        size: Long,
        mimeType: String,
        progress: (Long, Long, TransferStatus, String?) -> Unit
    ): Uri {
        return track(transfer, Socket()) { socket ->
            socket.connect(InetSocketAddress(transfer.session.address, port), HANDSHAKE_TIMEOUT_MS)
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            socket.tcpNoDelay = true
            socket.keepAlive = true
            transfer.session.securePayload(socket, client = true).use { payload ->
                payload.soTimeout = PAYLOAD_TIMEOUT_MS
                val (uri, output) = ShareTransferAdapter.createIncomingDownload(context, transfer.state.name, mimeType)
                    ?: throw IOException("Could not create download")
                var committed = false
                try {
                    output.use {
                        copyExact(payload.getInputStream(), it, size) { copied ->
                            progress(copied, size, TransferStatus.Receiving, null)
                        }
                    }
                    if (transfer.cancelled) throw IOException("Transfer cancelled")
                    ShareTransferAdapter.commitIncomingDownload(context, uri)
                    committed = true
                    uri
                } finally {
                    if (!committed) ShareTransferAdapter.discardIncomingDownload(context, uri)
                }
            }
        }
    }

    private fun withStagedFile(source: InputStream, transfer: Transfer, useFile: (File) -> Unit) {
        val staged = File.createTempFile("companion-transfer-", ".part", context.cacheDir)
        try {
            staged.outputStream().use { output ->
                val buffer = ByteArray(CHUNK_SIZE)
                while (!transfer.cancelled && transfer.session.paired) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
            }
            if (transfer.cancelled || !transfer.session.paired) throw IOException("Transfer cancelled")
            useFile(staged)
        } finally {
            staged.delete()
        }
    }

    private fun <S : Closeable, T> track(
        transfer: Transfer, resource: S, useResource: (S) -> T
    ): T = resource.use {
        val sessionSockets = transfer.session.payloadSockets()
        sessionSockets.add(resource)
        try {
            transfer.sockets.add(resource)
            useResource(resource)
        } finally {
            transfer.sockets.remove(resource)
            sessionSockets.remove(resource)
        }
    }

    private fun copyExact(source: InputStream, output: OutputStream, size: Long, progress: (Long) -> Unit) {
        val buffer = ByteArray(CHUNK_SIZE)
        var copied = 0L
        while (copied < size) {
            val bytes = source.read(buffer, 0, minOf(size - copied, buffer.size.toLong()).toInt())
            if (bytes < 0) throw EOFException("Transfer ended before the declared size")
            if (bytes == 0) continue
            output.write(buffer, 0, bytes)
            copied += bytes
            progress(copied)
        }
        output.flush()
    }

    private companion object {
        const val OFFER_TIMEOUT_MS = 10_000L
        const val PAYLOAD_TIMEOUT_MS = 15_000
        const val CHUNK_SIZE = 64 * 1024
    }
}
