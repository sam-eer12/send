package com.androidmac.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.androidmac.companion.CompanionUiState
import com.androidmac.companion.PeerMacDevice
import com.androidmac.companion.R
import com.androidmac.companion.ServiceConnectionState

@Composable
fun SettingsScreen(
    uiState: CompanionUiState,
    notificationAccessGranted: Boolean,
    callPermissionGranted: Boolean,
    onBack: () -> Unit,
    onStartLink: () -> Unit,
    onStopLink: () -> Unit,
    onToggleAutoAccept: (Boolean) -> Unit,
    onOpenNotificationFilters: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onEnableCallAlerts: () -> Unit,
    onConnectByAddress: (String) -> Unit,
    onUnpairPeer: (PeerMacDevice) -> Unit
) {
    var showConnectDialog by remember { mutableStateOf(false) }
    var hostInput by remember { mutableStateOf("") }

    if (showConnectDialog) {
        AlertDialog(
            onDismissRequest = { showConnectDialog = false },
            containerColor = KinColors.GlassSurfaceElevated,
            titleContentColor = KinColors.InkPrimary,
            textContentColor = KinColors.InkSecondary,
            title = { Text("Connect another device") },
            text = {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    label = { Text("Mac IPv4 address or hostname") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = KinColors.Cobalt,
                        unfocusedBorderColor = KinColors.Hairline,
                        focusedTextColor = KinColors.InkPrimary,
                        unfocusedTextColor = KinColors.InkPrimary
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = hostInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onConnectByAddress(trimmed)
                            showConnectDialog = false
                            hostInput = ""
                        }
                    },
                    enabled = hostInput.isNotBlank()
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showConnectDialog = false }) { Text("Cancel") }
            }
        )
    }

    val linkActive = uiState.serviceState == ServiceConnectionState.Discovering ||
        uiState.serviceState == ServiceConnectionState.Connected
    val pairedPeers = remember(uiState.peers) { uiState.peers.filter { it.paired } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LiquidGlassIconButton(onClick = onBack, size = 40.dp) {
                    Text("←", color = KinColors.InkPrimary, style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.titleLarge,
                    color = KinColors.InkPrimary
                )
            }
        }

        // Your devices section (matching Android settings mockup)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Your devices",
                    style = MaterialTheme.typography.titleSmall,
                    color = KinColors.InkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                LiquidGlassCard(cornerRadius = 24.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // This phone
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(KinColors.Cobalt, KinColors.Indigo))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_phone_device),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    uiState.localDeviceName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = KinColors.InkPrimary
                                )
                                val phoneBat = uiState.battery.currentCharge.takeIf { it >= 0 }?.let { " · $it%" } ?: ""
                                Text(
                                    "This phone$phoneBat",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KinColors.InkSecondary
                                )
                            }
                        }

                        for (peer in pairedPeers) {
                            HorizontalDivider(color = KinColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(KinColors.Cobalt, KinColors.Indigo))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_ms_computer),
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        peer.deviceName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = KinColors.InkPrimary
                                    )
                                    val status = buildString {
                                        append("Your computer")
                                        append(if (peer.connected) " · Connected" else " · Offline")
                                        peer.batteryCharge?.let { append(" · $it%") }
                                    }
                                    Text(
                                        status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KinColors.InkSecondary
                                    )
                                }
                                TextButton(onClick = { onUnpairPeer(peer) }) {
                                    Text("Unpair", color = KinColors.Rose)
                                }
                            }
                        }

                        HorizontalDivider(color = KinColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showConnectDialog = true }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(KinColors.Cobalt.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_ms_computer_arrow_up),
                                    contentDescription = null,
                                    tint = KinColors.Cobalt,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Text(
                                "Connect another device",
                                style = MaterialTheme.typography.titleSmall,
                                color = KinColors.InkPrimary
                            )
                        }
                    }
                }
            }
        }

        // Preferences Card
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Preferences",
                    style = MaterialTheme.typography.titleSmall,
                    color = KinColors.InkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                LiquidGlassCard(cornerRadius = 24.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsActionRow(
                            title = "Notifications",
                            subtitle = if (notificationAccessGranted) {
                                "${uiState.allowedNotificationPackages.size} apps mirrored"
                            } else {
                                "Tap to grant notification access"
                            },
                            onClick = {
                                if (notificationAccessGranted) onOpenNotificationFilters()
                                else onOpenNotificationSettings()
                            },
                            trailing = {
                                TextButton(onClick = onOpenNotificationFilters) {
                                    Text("Apps", color = KinColors.Cobalt)
                                }
                            }
                        )

                        HorizontalDivider(color = KinColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))

                        SettingsActionRow(
                            title = "Call alerts",
                            subtitle = if (callPermissionGranted) "On" else "Tap to enable incoming call alerts",
                            onClick = { if (!callPermissionGranted) onEnableCallAlerts() }
                        )

                        HorizontalDivider(color = KinColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-accept", style = MaterialTheme.typography.titleSmall, color = KinColors.InkPrimary)
                                Text(
                                    if (uiState.autoAcceptFromPaired) "From my paired devices" else "Ask before saving files",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KinColors.InkSecondary
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = uiState.autoAcceptFromPaired,
                                onCheckedChange = onToggleAutoAccept,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = KinColors.Cobalt
                                )
                            )
                        }

                        HorizontalDivider(color = KinColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))

                        SettingsActionRow(
                            title = "Default save location",
                            subtitle = "Downloads",
                            onClick = {}
                        )

                        HorizontalDivider(color = KinColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Local-network link", style = MaterialTheme.typography.titleSmall, color = KinColors.InkPrimary)
                                Text(
                                    if (linkActive) "Active on local Wi-Fi" else "Stopped",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KinColors.InkSecondary
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = linkActive,
                                onCheckedChange = { enabled ->
                                    if (enabled) onStartLink() else onStopLink()
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = KinColors.Cobalt
                                )
                            )
                        }
                    }
                }
            }
        }

        // About Kin
        item {
            LiquidGlassCard(cornerRadius = 22.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Kin", style = MaterialTheme.typography.titleSmall, color = KinColors.InkPrimary)
                    Text(
                        "Local-network Mac companion · KDE Connect v8 · v0.1.0",
                        style = MaterialTheme.typography.bodySmall,
                        color = KinColors.InkSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = KinColors.InkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = KinColors.InkSecondary)
        }
        trailing?.invoke()
    }
}
