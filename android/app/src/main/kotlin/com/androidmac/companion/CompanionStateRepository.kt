package com.androidmac.companion

import com.androidmac.companion.protocol.BatteryBody
import com.androidmac.companion.protocol.DeviceType
import com.androidmac.companion.protocol.IdentityBody
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class PendingPairingPrompt(
    val deviceId: String,
    val deviceName: String,
    val verificationCode: String,
    val incoming: Boolean
)

data class FileTransferState(
    val id: String,
    val name: String,
    val size: Long,
    val transferred: Long = 0,
    val status: TransferStatus
)

enum class TransferStatus { Offered, Sending, Receiving, Completed, Failed, Cancelled }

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
    val transfers: List<FileTransferState> = emptyList()
)

class CompanionStateRepository(
    localDeviceId: String,
    localDeviceName: String,
    private val settings: android.content.SharedPreferences
) {
    private val _state = MutableStateFlow(
        CompanionUiState(
            localDeviceId = localDeviceId,
            localDeviceName = localDeviceName,
            allowedNotificationPackages = settings.getStringSet("notification_apps", emptySet()).orEmpty().toSet()
        )
    )
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    fun setServiceState(serviceState: ServiceConnectionState, note: String) {
        _state.update { it.copy(serviceState = serviceState, lastStatusNote = note) }
    }

    fun updateBattery(battery: BatteryBody) {
        _state.update { it.copy(battery = battery) }
    }

    fun upsertDiscoveredPeer(
        identity: IdentityBody,
        hostAddress: String,
        paired: Boolean,
        authenticated: Boolean = false
    ) {
        if (identity.deviceId == _state.value.localDeviceId) return
        val port = identity.tcpPort ?: 1716
        _state.update { current ->
            val existing = current.peers.find { it.deviceId == identity.deviceId }
            if (!authenticated && existing?.connected == true) return@update current
            val updatedPeer = PeerMacDevice(
                deviceId = identity.deviceId,
                deviceName = identity.deviceName,
                deviceType = identity.deviceType,
                address = hostAddress,
                tcpPort = port,
                paired = paired,
                connected = authenticated,
                lastSeenMs = System.currentTimeMillis()
            )
            val remaining = current.peers.filterNot { it.deviceId == identity.deviceId }
            current.copy(peers = (listOf(updatedPeer) + remaining).let { peers ->
                peers.filter { it.paired || it.connected } +
                    peers.filterNot { it.paired || it.connected }.take(24)
            })
        }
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
    }

    fun markPaired(deviceId: String, paired: Boolean) {
        _state.update { current ->
            val updated = current.peers.map { peer ->
                if (peer.deviceId == deviceId) peer.copy(paired = paired) else peer
            }
            current.copy(
                peers = updated,
                pendingPairing = current.pendingPairing?.takeUnless { it.deviceId == deviceId }
            )
        }
    }

    fun toggleAllowedPackage(packageName: String, enabled: Boolean) {
        _state.update { current ->
            val next = current.allowedNotificationPackages.toMutableSet()
            if (enabled) next.add(packageName) else next.remove(packageName)
            current.copy(allowedNotificationPackages = next)
        }
        settings.edit().putStringSet("notification_apps", _state.value.allowedNotificationPackages).apply()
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

    private companion object {
        val activeTransfers = setOf(TransferStatus.Offered, TransferStatus.Sending, TransferStatus.Receiving)
    }
}
