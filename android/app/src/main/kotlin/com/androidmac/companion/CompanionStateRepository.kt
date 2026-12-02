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
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class PendingPairingPrompt(
    val deviceId: String,
    val deviceName: String,
    val verificationCode: String
)

data class CompanionUiState(
    val localDeviceId: String,
    val localDeviceName: String,
    val serviceState: ServiceConnectionState = ServiceConnectionState.Stopped,
    val battery: BatteryBody = BatteryBody(),
    val peers: List<PeerMacDevice> = emptyList(),
    val pendingPairing: PendingPairingPrompt? = null,
    val allowedNotificationPackages: Set<String> = emptySet(),
    val lastStatusNote: String = "Local-network link is stopped",
    val pendingShareSummary: String? = null
)

class CompanionStateRepository(
    localDeviceId: String,
    localDeviceName: String
) {
    private val _state = MutableStateFlow(
        CompanionUiState(
            localDeviceId = localDeviceId,
            localDeviceName = localDeviceName
        )
    )
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    fun setServiceState(serviceState: ServiceConnectionState, note: String) {
        _state.update { it.copy(serviceState = serviceState, lastStatusNote = note) }
    }

    fun updateBattery(battery: BatteryBody) {
        _state.update { it.copy(battery = battery) }
    }

    fun upsertDiscoveredPeer(identity: IdentityBody, hostAddress: String) {
        if (identity.deviceId == _state.value.localDeviceId) return
        val port = identity.tcpPort ?: 1716
        _state.update { current ->
            val existing = current.peers.find { it.deviceId == identity.deviceId }
            val updatedPeer = PeerMacDevice(
                deviceId = identity.deviceId,
                deviceName = identity.deviceName,
                deviceType = identity.deviceType,
                address = hostAddress,
                tcpPort = port,
                paired = existing?.paired ?: false,
                lastSeenMs = System.currentTimeMillis()
            )
            val remaining = current.peers.filterNot { it.deviceId == identity.deviceId }
            current.copy(peers = listOf(updatedPeer) + remaining)
        }
    }

    fun setPendingPairing(prompt: PendingPairingPrompt?) {
        _state.update { it.copy(pendingPairing = prompt) }
    }

    fun markPaired(deviceId: String, paired: Boolean) {
        _state.update { current ->
            val updated = current.peers.map { peer ->
                if (peer.deviceId == deviceId) peer.copy(paired = paired) else peer
            }
            current.copy(peers = updated, pendingPairing = null)
        }
    }

    fun toggleAllowedPackage(packageName: String, enabled: Boolean) {
        _state.update { current ->
            val next = current.allowedNotificationPackages.toMutableSet()
            if (enabled) next.add(packageName) else next.remove(packageName)
            current.copy(allowedNotificationPackages = next)
        }
    }

    fun setPendingShareSummary(summary: String?) {
        _state.update { it.copy(pendingShareSummary = summary) }
    }
}
