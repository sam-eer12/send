package com.androidmac.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.androidmac.companion.CompanionUiState
import com.androidmac.companion.PeerMacDevice
import com.androidmac.companion.ServiceConnectionState
import com.androidmac.companion.TransferStatus

@Composable
fun DevicesScreen(
    uiState: CompanionUiState,
    onStartLink: () -> Unit,
    onStopLink: () -> Unit,
    onSendClipboard: () -> Unit,
    onSendSharedItem: (() -> Unit)?,
    onPickFiles: () -> Unit,
    onEnableCallAlerts: (() -> Unit)?,
    onOpenNotificationFilters: () -> Unit,
    onSelectPeer: (PeerMacDevice) -> Unit,
    onPairPeer: (PeerMacDevice) -> Unit,
    onUnpairPeer: (PeerMacDevice) -> Unit,
    onAcceptPendingPairing: (String) -> Unit,
    onDeclinePendingPairing: () -> Unit,
    onAnswerTransfer: (String, Boolean) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onRefreshDiscovery: () -> Unit = {},
    onConnectByAddress: (String) -> Unit = {}
) {
    var showConnectByIpDialog by remember { mutableStateOf(false) }
    var hostInput by remember { mutableStateOf("") }

    if (showConnectByIpDialog) {
        AlertDialog(
            onDismissRequest = { showConnectByIpDialog = false },
            title = { Text("Connect by IP or Hostname") },
            text = {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    label = { Text("IPv4 address or hostname") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = hostInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onConnectByAddress(trimmed)
                            showConnectByIpDialog = false
                            hostInput = ""
                        }
                    },
                    enabled = hostInput.isNotBlank()
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConnectByIpDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val pending = uiState.pendingPairing
    if (pending != null) {
        AlertDialog(
            onDismissRequest = onDeclinePendingPairing,
            title = { Text("Pair with ${pending.deviceName}?") },
            text = {
                val instruction = if (pending.incoming) "Check that the codes match before pairing."
                    else "Check that the codes match and confirm on the Mac."
                Text("$instruction\n\n${pending.verificationCode}")
            },
            confirmButton = {
                if (pending.incoming) {
                    Button(onClick = { onAcceptPendingPairing(pending.deviceId) }) { Text("Pair") }
                }
            },
            dismissButton = {
                TextButton(onClick = onDeclinePendingPairing) {
                    Text(if (pending.incoming) "Decline" else "Cancel")
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Connection Status", style = MaterialTheme.typography.titleMedium)
                    Text(uiState.lastStatusNote, style = MaterialTheme.typography.bodyMedium)
                    val batteryText = if (uiState.battery.currentCharge >= 0) {
                        "${uiState.battery.currentCharge}%${if (uiState.battery.isCharging) " · Charging" else ""}"
                    } else {
                        "Reading battery…"
                    }
                    Text("Phone battery: $batteryText", style = MaterialTheme.typography.bodySmall)
                    if (uiState.pendingShareSummary != null) {
                        Text(
                            uiState.pendingShareSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (uiState.serviceState == ServiceConnectionState.Stopped ||
                            uiState.serviceState == ServiceConnectionState.DisconnectedBySystem
                        ) {
                            Button(onClick = onStartLink) {
                                Text("Start Link")
                            }
                        } else {
                            OutlinedButton(onClick = onStopLink) {
                                Text("Stop Link")
                            }
                        }
                        OutlinedButton(onClick = onOpenNotificationFilters) {
                            Text("Notification Apps")
                        }
                    }
                    onEnableCallAlerts?.let {
                        OutlinedButton(onClick = it) { Text("Enable Call Alerts") }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Quick Actions", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onSendClipboard) {
                            Text("Send Clipboard")
                        }
                        OutlinedButton(onClick = onPickFiles) {
                            Text("Send Files")
                        }
                    }
                    onSendSharedItem?.let {
                        OutlinedButton(onClick = it) { Text("Send Shared Item") }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Macs on Local Network", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onRefreshDiscovery) {
                        Text("Refresh")
                    }
                    TextButton(onClick = { showConnectByIpDialog = true }) {
                        Text("Connect by IP")
                    }
                }
            }
        }

        if (uiState.peers.isEmpty()) {
            item {
                Text(
                    "No Macs discovered yet. Start the Companion app on your Mac on the same Wi-Fi.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(uiState.peers, key = { it.deviceId }) { peer ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(peer.deviceName, style = MaterialTheme.typography.titleSmall)
                            val status = when {
                                peer.certificateMismatch -> "Certificate changed · Unpair to re-pair"
                                peer.paired && peer.connected -> "Connected"
                                peer.paired -> "Paired · offline"
                                peer.connected -> "Ready to pair"
                                else -> "Discovered"
                            }
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (peer.certificateMismatch) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (peer.paired) {
                            Column {
                                if (peer.connected) {
                                    OutlinedButton(
                                        onClick = { onSelectPeer(peer) },
                                        enabled = uiState.selectedPeerId != peer.deviceId
                                    ) {
                                        Text(if (uiState.selectedPeerId == peer.deviceId) "Selected" else "Send to this Mac")
                                    }
                                }
                                TextButton(onClick = { onUnpairPeer(peer) }) { Text("Unpair") }
                            }
                        } else {
                            Button(onClick = { onPairPeer(peer) }, enabled = peer.connected) {
                                Text("Pair")
                            }
                        }
                    }
                }
            }
        }

        if (uiState.transfers.isNotEmpty()) {
            item { Text("Transfers", style = MaterialTheme.typography.titleMedium) }
            items(uiState.transfers, key = { it.id }) { transfer ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(transfer.name, style = MaterialTheme.typography.titleSmall)
                        Text(transfer.status.name)
                        when (transfer.status) {
                            TransferStatus.Offered -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onAnswerTransfer(transfer.id, true) }) { Text("Accept") }
                                TextButton(onClick = { onAnswerTransfer(transfer.id, false) }) { Text("Decline") }
                            }
                            TransferStatus.Sending, TransferStatus.Receiving -> {
                                if (transfer.size > 0) LinearProgressIndicator(
                                    progress = { (transfer.transferred.toDouble() / transfer.size).toFloat() },
                                    modifier = Modifier.fillMaxWidth()
                                ) else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                TextButton(onClick = { onCancelTransfer(transfer.id) }) { Text("Cancel") }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}
