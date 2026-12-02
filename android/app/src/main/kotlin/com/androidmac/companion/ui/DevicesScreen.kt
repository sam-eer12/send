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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.androidmac.companion.CompanionUiState
import com.androidmac.companion.PeerMacDevice
import com.androidmac.companion.ServiceConnectionState

@Composable
fun DevicesScreen(
    uiState: CompanionUiState,
    onStartLink: () -> Unit,
    onStopLink: () -> Unit,
    onSendClipboard: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenNotificationFilters: () -> Unit,
    onPairPeer: (PeerMacDevice) -> Unit,
    onUnpairPeer: (PeerMacDevice) -> Unit,
    onAcceptPendingPairing: (String) -> Unit,
    onDeclinePendingPairing: () -> Unit
) {
    val pending = uiState.pendingPairing
    if (pending != null) {
        AlertDialog(
            onDismissRequest = onDeclinePendingPairing,
            title = { Text("Pair with ${pending.deviceName}?") },
            text = { Text("Confirm matching verification code: ${pending.verificationCode}") },
            confirmButton = {
                Button(onClick = { onAcceptPendingPairing(pending.deviceId) }) {
                    Text("Pair")
                }
            },
            dismissButton = {
                TextButton(onClick = onDeclinePendingPairing) {
                    Text("Decline")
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
                }
            }
        }

        item {
            Text("Macs on Local Network", style = MaterialTheme.typography.titleMedium)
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
                            Text(
                                "${peer.address}:${peer.tcpPort} · ${if (peer.paired) "Paired" else "Discovered"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (peer.paired) {
                            OutlinedButton(onClick = { onUnpairPeer(peer) }) {
                                Text("Unpair")
                            }
                        } else {
                            Button(onClick = { onPairPeer(peer) }) {
                                Text("Pair")
                            }
                        }
                    }
                }
            }
        }
    }
}
