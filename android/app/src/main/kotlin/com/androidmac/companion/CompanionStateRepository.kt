package com.androidmac.companion

import com.androidmac.companion.protocol.BatteryBody
import com.androidmac.companion.protocol.DeviceType
import com.androidmac.companion.protocol.IdentityBody
import com.androidmac.companion.protocol.TrustedPeerRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

enum class ServiceConnectionState {
    Stopped,
    Discovering,
    Connected,
    DisconnectedBySystem
}

data class PeerMacDevice(
    val deviceId: String,
    val deviceName: String,
    val deviceType: DeviceType,
    val address: String,
    val tcpPort: Int,
    val paired: Boolean = false,
    val connected: Boolean = false,
    val certificateMismatch: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val batteryCharge: Int? = null,
    val batteryCharging: Boolean = false,
    val batteryUpdatedAtMs: Long = 0L
)

data class PendingPairingPrompt(
    val deviceId: String,
    val deviceName: String,
    val verificationCode: String,
    val incoming: Boolean
)

enum class TransferDirection { Incoming, Outgoing }

data class FileTransferState(
    val id: String,
    val name: String,
    val size: Long,
    val transferred: Long = 0,
    val status: TransferStatus,
    val peerDeviceId: String = "",
    val peerDeviceName: String = "",
    val direction: TransferDirection = TransferDirection.Incoming,
    val savedUri: String? = null,
    val mimeType: String? = null
)

enum class TransferStatus { Offered, Sending, Receiving, Completed, Failed, Cancelled }

data class ReceivedFileRecord(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val contentUri: String,
    val sizeBytes: Long,
    val senderDeviceId: String,
    val senderDeviceName: String,
    val receivedAtMs: Long
)

data class CompanionUiState(
    val localDeviceId: String,
    val localDeviceName: String,
    val serviceState: ServiceConnectionState = ServiceConnectionState.Stopped,
    val battery: BatteryBody = BatteryBody(),
    val peers: List<PeerMacDevice> = emptyList(),
    val pendingPairing: PendingPairingPrompt? = null,
    val selectedPeerId: String? = null,
    val allowedNotificationPackages: Set<String> = emptySet(),
    val lastStatusNote: String = "Local-network link is stopped",
    val pendingShareSummary: String? = null,
    val transfers: List<FileTransferState> = emptyList(),
    val receivedFiles: List<ReceivedFileRecord> = emptyList(),
    val autoAcceptFromPaired: Boolean = true,
    val hasCompletedOnboarding: Boolean = false
)

class CompanionStateRepository(
    localDeviceId: String,
    localDeviceName: String,
    private val settings: android.content.SharedPreferences,
    private val onStateSynced: ((CompanionUiState) -> Unit)? = null
) {
    private val _state = MutableStateFlow(
        CompanionUiState(
            localDeviceId = localDeviceId,
            localDeviceName = localDeviceName,
            allowedNotificationPackages = settings.getStringSet(KEY_NOTIFICATION_APPS, emptySet()).orEmpty().toSet(),
            receivedFiles = loadReceivedFiles(),
            autoAcceptFromPaired = settings.getBoolean(KEY_AUTO_ACCEPT, true),
            hasCompletedOnboarding = settings.getBoolean(KEY_ONBOARDED, false)
        )
    )
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    private fun notifySynced() {
        onStateSynced?.invoke(_state.value)
    }

    fun setServiceState(serviceState: ServiceConnectionState, note: String) {
        _state.update { it.copy(serviceState = serviceState, lastStatusNote = note) }
        notifySynced()
    }

    fun updateBattery(battery: BatteryBody) {
        _state.update { it.copy(battery = battery) }
        notifySynced()
    }

    fun updatePeerBattery(deviceId: String, battery: BatteryBody) {
        if (battery.currentCharge < 0) return
        val clamped = battery.currentCharge.coerceIn(0, 100)
        val now = System.currentTimeMillis()
        _state.update { current ->
            current.copy(
                peers = current.peers.map { peer ->
                    if (peer.deviceId == deviceId) {
                        peer.copy(
                            batteryCharge = clamped,
                            batteryCharging = battery.isCharging,
                            batteryUpdatedAtMs = now
                        )
                    } else {
                        peer
                    }
                }
            )
        }
        notifySynced()
    }

    fun upsertDiscoveredPeer(
        identity: IdentityBody,
        hostAddress: String,
        paired: Boolean,
        authenticated: Boolean = false
    ) {
        if (identity.deviceId == _state.value.localDeviceId) return
        _state.update { current ->
            val existing = current.peers.find { it.deviceId == identity.deviceId }
            if (!authenticated && existing?.connected == true) return@update current
            val port = identity.tcpPort ?: existing?.tcpPort ?: 1716
            val updatedPeer = PeerMacDevice(
                deviceId = identity.deviceId,
                deviceName = identity.deviceName,
                deviceType = identity.deviceType,
                address = hostAddress.ifEmpty { existing?.address.orEmpty() },
                tcpPort = port,
                paired = paired,
                connected = authenticated,
                certificateMismatch = if (authenticated) false else existing?.certificateMismatch == true,
                lastSeenMs = System.currentTimeMillis(),
                batteryCharge = existing?.batteryCharge,
                batteryCharging = existing?.batteryCharging == true,
                batteryUpdatedAtMs = existing?.batteryUpdatedAtMs ?: 0L
            )
            val remaining = current.peers.filterNot { it.deviceId == identity.deviceId }
            current.copy(
                peers = (listOf(updatedPeer) + remaining).let { peers ->
                    peers.filter { it.paired || it.connected } +
                        peers.filterNot { it.paired || it.connected }.take(24)
                }
            )
        }
        notifySynced()
    }

    fun restoreTrustedPeers(records: List<TrustedPeerRecord>) {
        if (records.isEmpty()) return
        _state.update { current ->
            val byId = current.peers.associateBy { it.deviceId }.toMutableMap()
            for (record in records) {
                if (record.deviceId == current.localDeviceId) continue
                val existing = byId[record.deviceId]
                if (existing == null) {
                    byId[record.deviceId] = PeerMacDevice(
                        deviceId = record.deviceId,
                        deviceName = record.deviceName,
                        deviceType = record.deviceType,
                        address = record.lastAddress.orEmpty(),
                        tcpPort = record.lastPort ?: 1716,
                        paired = true,
                        connected = false,
                        certificateMismatch = false,
                        lastSeenMs = 0L
                    )
                } else if (!existing.connected && !existing.paired) {
                    byId[record.deviceId] = existing.copy(paired = true)
                }
            }
            val ordered = byId.values.toList()
            current.copy(
                peers = ordered.filter { it.paired || it.connected } +
                    ordered.filterNot { it.paired || it.connected }.take(24)
            )
        }
        notifySynced()
    }

    fun markCertificateMismatch(identity: IdentityBody, hostAddress: String) {
        if (identity.deviceId == _state.value.localDeviceId) return
        _state.update { current ->
            val existing = current.peers.find { it.deviceId == identity.deviceId }
            if (existing?.connected == true) return@update current
            val port = identity.tcpPort ?: existing?.tcpPort ?: 1716
            val updated = PeerMacDevice(
                deviceId = identity.deviceId,
                deviceName = identity.deviceName,
                deviceType = identity.deviceType,
                address = hostAddress.ifEmpty { existing?.address.orEmpty() },
                tcpPort = port,
                paired = true,
                connected = false,
                certificateMismatch = true,
                lastSeenMs = System.currentTimeMillis(),
                batteryCharge = existing?.batteryCharge,
                batteryCharging = existing?.batteryCharging == true,
                batteryUpdatedAtMs = existing?.batteryUpdatedAtMs ?: 0L
            )
            val remaining = current.peers.filterNot { it.deviceId == identity.deviceId }
            current.copy(peers = listOf(updated) + remaining)
        }
        notifySynced()
    }

    fun setPendingPairing(prompt: PendingPairingPrompt?) {
        _state.update { it.copy(pendingPairing = prompt) }
    }

    fun clearPairing(deviceId: String) {
        _state.update { if (it.pendingPairing?.deviceId == deviceId) it.copy(pendingPairing = null) else it }
    }

    fun disconnect(deviceId: String) {
        _state.update { current ->
            current.copy(peers = current.peers.map {
                if (it.deviceId == deviceId) it.copy(connected = false) else it
            })
        }
        clearPairing(deviceId)
        notifySynced()
    }

    fun markPaired(deviceId: String, paired: Boolean) {
        _state.update { current ->
            val updated = current.peers.map { peer ->
                if (peer.deviceId == deviceId) {
                    peer.copy(
                        paired = paired,
                        certificateMismatch = if (!paired) false else peer.certificateMismatch,
                        batteryCharge = if (!paired) null else peer.batteryCharge,
                        batteryCharging = if (!paired) false else peer.batteryCharging
                    )
                } else {
                    peer
                }
            }
            current.copy(
                peers = updated,
                pendingPairing = current.pendingPairing?.takeUnless { it.deviceId == deviceId }
            )
        }
        notifySynced()
    }

    fun toggleAllowedPackage(packageName: String, enabled: Boolean) {
        _state.update { current ->
            val next = current.allowedNotificationPackages.toMutableSet()
            if (enabled) next.add(packageName) else next.remove(packageName)
            current.copy(allowedNotificationPackages = next)
        }
        settings.edit().putStringSet(KEY_NOTIFICATION_APPS, _state.value.allowedNotificationPackages).apply()
    }

    fun setAutoAcceptFromPaired(enabled: Boolean) {
        _state.update { it.copy(autoAcceptFromPaired = enabled) }
        settings.edit().putBoolean(KEY_AUTO_ACCEPT, enabled).apply()
    }

    fun setHasCompletedOnboarding(completed: Boolean) {
        _state.update { it.copy(hasCompletedOnboarding = completed) }
        settings.edit().putBoolean(KEY_ONBOARDED, completed).apply()
    }

    fun setPendingShareSummary(summary: String?) {
        _state.update { it.copy(pendingShareSummary = summary) }
    }

    fun selectPeer(deviceId: String) {
        _state.update { it.copy(selectedPeerId = deviceId) }
    }

    fun updateTransfer(transfer: FileTransferState) {
        _state.update { current ->
            val entries = listOf(transfer) + current.transfers.filterNot { it.id == transfer.id }
            val active = entries.filter { it.status in activeTransfers }
            current.copy(transfers = active + entries.filterNot { it.status in activeTransfers }.take(20))
        }
    }

    fun addReceivedFile(record: ReceivedFileRecord) {
        _state.update { current ->
            val updated = (listOf(record) + current.receivedFiles.filterNot { it.id == record.id }).take(MAX_RECEIVED_HISTORY)
            persistReceivedFiles(updated)
            current.copy(receivedFiles = updated)
        }
    }

    fun removeReceivedFile(id: String) {
        _state.update { current ->
            val updated = current.receivedFiles.filterNot { it.id == id }
            persistReceivedFiles(updated)
            current.copy(receivedFiles = updated)
        }
    }

    private fun persistReceivedFiles(records: List<ReceivedFileRecord>) {
        val array = JSONArray()
        for (record in records) {
            array.put(
                JSONObject().apply {
                    put("id", record.id)
                    put("fileName", record.fileName)
                    put("mimeType", record.mimeType)
                    put("contentUri", record.contentUri)
                    put("sizeBytes", record.sizeBytes)
                    put("senderDeviceId", record.senderDeviceId)
                    put("senderDeviceName", record.senderDeviceName)
                    put("receivedAtMs", record.receivedAtMs)
                }
            )
        }
        settings.edit().putString(KEY_RECEIVED_FILES, array.toString()).apply()
    }

    private fun loadReceivedFiles(): List<ReceivedFileRecord> {
        val raw = settings.getString(KEY_RECEIVED_FILES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        ReceivedFileRecord(
                            id = obj.getString("id"),
                            fileName = obj.getString("fileName"),
                            mimeType = obj.optString("mimeType", "application/octet-stream"),
                            contentUri = obj.getString("contentUri"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            senderDeviceId = obj.optString("senderDeviceId", ""),
                            senderDeviceName = obj.optString("senderDeviceName", "Mac"),
                            receivedAtMs = obj.optLong("receivedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_NOTIFICATION_APPS = "notification_apps"
        const val KEY_RECEIVED_FILES = "received_files_v1"
        const val KEY_AUTO_ACCEPT = "auto_accept_from_paired"
        const val KEY_ONBOARDED = "has_completed_onboarding"
        const val MAX_RECEIVED_HISTORY = 60
        val activeTransfers = setOf(TransferStatus.Offered, TransferStatus.Sending, TransferStatus.Receiving)
    }
}
