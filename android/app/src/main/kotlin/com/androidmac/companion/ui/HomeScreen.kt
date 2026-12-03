package com.androidmac.companion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.androidmac.companion.CompanionUiState
import com.androidmac.companion.PeerMacDevice
import com.androidmac.companion.R
import com.androidmac.companion.ReceivedFileRecord
import com.androidmac.companion.ServiceConnectionState
import com.androidmac.companion.TransferDirection
import com.androidmac.companion.TransferStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    uiState: CompanionUiState,
    hasPendingShare: Boolean,
    onStartLink: () -> Unit,
    onStopLink: () -> Unit,
    onSendClipboard: (String?) -> Unit,
    onSendSharedItem: () -> Unit,
    onSendSharedItemToPeer: (String) -> Unit,
    onPickFilesForPeer: (String?) -> Unit,
    onPairPeer: (PeerMacDevice) -> Unit,
    onUnpairPeer: (PeerMacDevice) -> Unit,
    onAcceptPendingPairing: (String) -> Unit,
    onDeclinePendingPairing: () -> Unit,
    onAnswerTransfer: (String, Boolean) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onConnectByAddress: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onDismissStatusSummary: () -> Unit,
    onRemoveReceivedFile: (String) -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotion()
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var showConnectByIpDialog by remember { mutableStateOf(false) }
    var hostInput by remember { mutableStateOf("") }
    var inspectedPeer by remember { mutableStateOf<PeerMacDevice?>(null) }
    var inspectedFile by remember { mutableStateOf<ReceivedFileRecord?>(null) }

    val query = searchQuery.trim().lowercase()
    val filteredPeers = remember(uiState.peers, query) {
        if (query.isEmpty()) uiState.peers
        else uiState.peers.filter { it.deviceName.lowercase().contains(query) }
    }
    val filteredReceived = remember(uiState.receivedFiles, query) {
        if (query.isEmpty()) uiState.receivedFiles
        else uiState.receivedFiles.filter {
            it.fileName.lowercase().contains(query) ||
                it.senderDeviceName.lowercase().contains(query)
        }
    }

    val activeTransfers = remember(uiState.transfers) {
        uiState.transfers.filter {
            it.status == TransferStatus.Offered ||
                it.status == TransferStatus.Sending ||
                it.status == TransferStatus.Receiving
        }
    }

    val sendingPeerIds = remember(activeTransfers) {
        activeTransfers
            .filter { it.direction == TransferDirection.Outgoing && it.status == TransferStatus.Sending }
            .map { it.peerDeviceId }
            .toSet()
    }

    val primaryConnectedMac = remember(uiState.peers, uiState.selectedPeerId) {
        val paired = uiState.peers.filter { it.paired }
        uiState.selectedPeerId?.let { id -> paired.find { it.deviceId == id } }
            ?: paired.firstOrNull { it.connected }
            ?: paired.firstOrNull()
    }

    if (showConnectByIpDialog) {
        AlertDialog(
            onDismissRequest = { showConnectByIpDialog = false },
            containerColor = KinColors.GlassSurfaceElevated,
            titleContentColor = KinColors.InkPrimary,
            textContentColor = KinColors.InkSecondary,
            title = { Text("Connect by IP or Hostname") },
            text = {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    label = { Text("IPv4 address or hostname") },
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
            containerColor = KinColors.GlassSurfaceElevated,
            titleContentColor = KinColors.InkPrimary,
            textContentColor = KinColors.InkSecondary,
            title = { Text("Pair with ${pending.deviceName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val instruction = if (pending.incoming) {
                        "Verify that the code matches on ${pending.deviceName} before pairing."
                    } else {
                        "Verify that the code matches and confirm on ${pending.deviceName}."
                    }
                    Text(instruction)
                    Text(
                        pending.verificationCode,
                        style = MaterialTheme.typography.headlineMedium,
                        color = KinColors.Cyan
                    )
                }
            },
            confirmButton = {
                if (pending.incoming) {
                    Button(onClick = { onAcceptPendingPairing(pending.deviceId) }) {
                        Text("Pair")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDeclinePendingPairing) {
                    Text(if (pending.incoming) "Decline" else "Cancel")
                }
            }
        )
    }

    inspectedPeer?.let { peer ->
        AlertDialog(
            onDismissRequest = { inspectedPeer = null },
            containerColor = KinColors.GlassSurfaceElevated,
            titleContentColor = KinColors.InkPrimary,
            textContentColor = KinColors.InkSecondary,
            title = { Text(peer.deviceName) },
            text = {
                val statusText = when {
                    peer.certificateMismatch -> "Security check failed · Unpair to pair again"
                    peer.paired && peer.connected -> {
                        val bat = peer.batteryCharge?.let { " · $it%" } ?: ""
                        "Paired · Connected$bat"
                    }
                    peer.paired -> "Paired · Offline"
                    peer.connected -> "Nearby · Ready to pair"
                    else -> "Discovered"
                }
                Text(statusText)
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (peer.paired && peer.connected) {
                        TextButton(onClick = {
                            inspectedPeer = null
                            onSendClipboard(peer.deviceId)
                        }) { Text("Clipboard") }
                        Button(onClick = {
                            inspectedPeer = null
                            onPickFilesForPeer(peer.deviceId)
                        }) { Text("Send Files") }
                    } else if (!peer.paired && peer.connected) {
                        Button(onClick = {
                            inspectedPeer = null
                            onPairPeer(peer)
                        }) { Text("Pair") }
                    } else {
                        Button(onClick = {
                            inspectedPeer = null
                            onRefreshDiscovery()
                        }) { Text("Refresh") }
                    }
                }
            },
            dismissButton = {
                if (peer.paired) {
                    TextButton(
                        onClick = {
                            inspectedPeer = null
                            onUnpairPeer(peer)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = KinColors.Rose)
                    ) { Text("Unpair") }
                } else {
                    TextButton(onClick = { inspectedPeer = null }) { Text("Close") }
                }
            }
        )
    }

    inspectedFile?.let { record ->
        AlertDialog(
            onDismissRequest = { inspectedFile = null },
            containerColor = KinColors.GlassSurfaceElevated,
            titleContentColor = KinColors.InkPrimary,
            textContentColor = KinColors.InkSecondary,
            title = {
                Text(
                    record.fileName,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                val formattedSize = Formatter.formatShortFileSize(context, record.sizeBytes)
                Text("From ${record.senderDeviceName} · $formattedSize")
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        copyRecordToClipboard(context, record)
                        inspectedFile = null
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ms_file_copy),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Copy")
                    }
                    Button(onClick = {
                        openReceivedFile(context, record)
                        inspectedFile = null
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ms_file_open),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Open")
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        shareReceivedFile(context, record)
                        inspectedFile = null
                    }) { Text("Share") }
                    TextButton(
                        onClick = {
                            onRemoveReceivedFile(record.id)
                            inspectedFile = null
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = KinColors.Rose)
                    ) { Text("Remove") }
                }
            }
        )
    }

    val linkActive = uiState.serviceState == ServiceConnectionState.Discovering ||
        uiState.serviceState == ServiceConnectionState.Connected

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Top Brand Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(KinColors.Cobalt, KinColors.Indigo)
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_stat_kin),
                            contentDescription = "Kin",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Kin",
                            style = MaterialTheme.typography.titleLarge,
                            color = KinColors.InkPrimary
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val dotColor = when {
                                uiState.peers.any { it.paired && it.connected } -> KinColors.Emerald
                                linkActive -> KinColors.Cyan
                                else -> KinColors.InkMuted
                            }
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = when {
                                    uiState.peers.any { it.paired && it.connected } -> "Local link active"
                                    linkActive -> "Searching Wi-Fi"
                                    else -> "Link paused"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = KinColors.InkSecondary
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LiquidGlassIconButton(
                        onClick = {
                            searchExpanded = !searchExpanded
                            if (!searchExpanded) searchQuery = ""
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ms_search),
                            contentDescription = "Search devices and files",
                            tint = KinColors.InkPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box {
                        LiquidGlassIconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_ms_more_vert),
                                contentDescription = "More options",
                                tint = KinColors.InkPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = KinColors.GlassSurfaceElevated
                        ) {
                            DropdownMenuItem(
                                text = { Text("Settings", color = KinColors.InkPrimary) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenSettings()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Refresh discovery", color = KinColors.InkPrimary) },
                                onClick = {
                                    menuExpanded = false
                                    onRefreshDiscovery()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Connect by IP…", color = KinColors.InkPrimary) },
                                onClick = {
                                    menuExpanded = false
                                    showConnectByIpDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Send clipboard", color = KinColors.InkPrimary) },
                                onClick = {
                                    menuExpanded = false
                                    onSendClipboard(null)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (linkActive) "Stop local link" else "Start local link",
                                        color = if (linkActive) KinColors.Rose else KinColors.Emerald
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    if (linkActive) onStopLink() else onStartLink()
                                }
                            )
                        }
                    }
                }
            }
        }

        // Inline Search Bar (smooth 180ms EaseOut, never scale(0))
        item {
            AnimatedVisibility(
                visible = searchExpanded,
                enter = if (reducedMotion) fadeIn(KinMotion.easeOutSpec(120))
                else fadeIn(KinMotion.easeOutSpec(KinMotion.POPOVER_MS)) +
                    scaleIn(initialScale = 0.96f, animationSpec = KinMotion.easeOutSpec(KinMotion.POPOVER_MS)),
                exit = if (reducedMotion) fadeOut(KinMotion.easeOutSpec(120))
                else fadeOut(KinMotion.easeOutSpec(KinMotion.POPOVER_MS)) +
                    scaleOut(targetScale = 0.96f, animationSpec = KinMotion.easeOutSpec(KinMotion.POPOVER_MS))
            ) {
                LiquidGlassCard(cornerRadius = 20.dp) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search devices or received files", color = KinColors.InkMuted) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_ms_search),
                                contentDescription = null,
                                tint = KinColors.InkSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedTextColor = KinColors.InkPrimary,
                            unfocusedTextColor = KinColors.InkPrimary
                        )
                    )
                }
            }
        }

        // Link Stopped / Pending Share / Status Pill
        if (!linkActive || hasPendingShare || uiState.pendingShareSummary != null) {
            item {
                LiquidGlassCard(
                    cornerRadius = 20.dp,
                    surfaceColor = KinColors.GlassSurfaceElevated.copy(alpha = 0.72f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = when {
                                    !linkActive -> "Local-network link is off"
                                    hasPendingShare -> "Item ready to send"
                                    else -> uiState.pendingShareSummary.orEmpty()
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = KinColors.InkPrimary
                            )
                            if (!linkActive) {
                                Text(
                                    text = "Start the link to discover your MacBook over Wi-Fi.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KinColors.InkSecondary
                                )
                            } else if (hasPendingShare && uiState.pendingShareSummary != null) {
                                Text(
                                    text = uiState.pendingShareSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KinColors.InkSecondary
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        when {
                            !linkActive -> LiquidGlassPill(
                                onClick = onStartLink,
                                tint = KinColors.Cobalt
                            ) {
                                Text("Start Link", color = Color.White, style = MaterialTheme.typography.labelMedium)
                            }
                            hasPendingShare -> LiquidGlassPill(
                                onClick = onSendSharedItem,
                                tint = KinColors.Cobalt
                            ) {
                                Text("Send", color = Color.White, style = MaterialTheme.typography.labelMedium)
                            }
                            else -> TextButton(onClick = onDismissStatusSummary) {
                                Text("Dismiss", color = KinColors.InkSecondary)
                            }
                        }
                    }
                }
            }
        }

        // Active Transfers Banner
        if (activeTransfers.isNotEmpty()) {
            items(activeTransfers, key = { it.id }) { transfer ->
                LiquidGlassCard(cornerRadius = 20.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val directionText = when (transfer.direction) {
                            TransferDirection.Outgoing -> "Sending to ${transfer.peerDeviceName.ifEmpty { "Mac" }}"
                            TransferDirection.Incoming ->
                                if (transfer.status == TransferStatus.Offered) "Incoming from ${transfer.peerDeviceName.ifEmpty { "Mac" }}"
                                else "Receiving from ${transfer.peerDeviceName.ifEmpty { "Mac" }}"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    transfer.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = KinColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    directionText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KinColors.Cobalt
                                )
                            }
                            if (transfer.status == TransferStatus.Sending || transfer.status == TransferStatus.Receiving) {
                                TextButton(onClick = { onCancelTransfer(transfer.id) }) {
                                    Text("Cancel", color = KinColors.InkSecondary)
                                }
                            }
                        }

                        if (transfer.status == TransferStatus.Offered) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LiquidGlassPill(
                                    onClick = { onAnswerTransfer(transfer.id, true) },
                                    tint = KinColors.Cobalt
                                ) {
                                    Text("Accept", color = Color.White, style = MaterialTheme.typography.labelMedium)
                                }
                                LiquidGlassPill(
                                    onClick = { onAnswerTransfer(transfer.id, false) }
                                ) {
                                    Text("Decline", color = KinColors.InkPrimary, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        } else if (transfer.size > 0) {
                            LinearProgressIndicator(
                                progress = { (transfer.transferred.toDouble() / transfer.size).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                                color = KinColors.Cobalt,
                                trackColor = KinColors.Hairline
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                                color = KinColors.Cobalt,
                                trackColor = KinColors.Hairline
                            )
                        }
                    }
                }
            }
        }

        // "Send directly" Section (matching Android homepage mockup)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "Send directly",
                    style = MaterialTheme.typography.titleMedium,
                    color = KinColors.Cobalt
                )

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    items(filteredPeers, key = { it.deviceId }) { peer ->
                        DirectSendPeerTile(
                            peer = peer,
                            isSending = peer.deviceId in sendingPeerIds,
                            reducedMotion = reducedMotion,
                            onTap = {
                                when {
                                    peer.paired && peer.connected && hasPendingShare -> onSendSharedItemToPeer(peer.deviceId)
                                    peer.paired && peer.connected -> onPickFilesForPeer(peer.deviceId)
                                    !peer.paired && peer.connected -> onPairPeer(peer)
                                    else -> inspectedPeer = peer
                                }
                            },
                            onLongPress = { inspectedPeer = peer }
                        )
                    }

                    item {
                        Column(
                            modifier = Modifier.width(78.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidGlassIconButton(
                                onClick = { showConnectByIpDialog = true },
                                size = 66.dp,
                                surfaceColor = KinColors.GlassSurface.copy(alpha = 0.72f)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_ms_computer_arrow_up),
                                    contentDescription = "Connect Mac by IP",
                                    tint = KinColors.InkSecondary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text(
                                text = if (filteredPeers.isEmpty()) "Add Mac" else "Connect",
                                style = MaterialTheme.typography.bodySmall,
                                color = KinColors.InkSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Compact Dual-Battery & Quick Actions Glass Strip
        item {
            LiquidGlassCard(cornerRadius = 22.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val phonePct = uiState.battery.currentCharge.takeIf { it >= 0 }?.let { "$it%" } ?: "—"
                        val macSummary = if (primaryConnectedMac != null) {
                            val macPct = primaryConnectedMac.batteryCharge?.let { "$it%" } ?: "—"
                            "${primaryConnectedMac.deviceName}: $macPct"
                        } else {
                            "No Mac paired"
                        }
                        Text(
                            text = "Phone $phonePct${if (uiState.battery.isCharging) " ⚡" else ""}",
                            style = MaterialTheme.typography.labelMedium,
                            color = KinColors.InkPrimary
                        )
                        Text(
                            text = macSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = KinColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassPill(
                            onClick = { onSendClipboard(primaryConnectedMac?.deviceId) },
                            modifier = Modifier
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_ms_file_copy),
                                contentDescription = "Send clipboard",
                                tint = KinColors.InkPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("Clipboard", color = KinColors.InkPrimary, style = MaterialTheme.typography.labelMedium)
                        }
                        LiquidGlassPill(
                            onClick = { onPickFilesForPeer(primaryConnectedMac?.deviceId) },
                            tint = KinColors.Cobalt
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_ms_computer_arrow_up),
                                contentDescription = "Send files",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("Send", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // "Received" 2-Column Grid Section (matching Android homepage mockup)
        item {
            Text(
                text = "Received",
                style = MaterialTheme.typography.titleMedium,
                color = KinColors.InkSecondary
            )
        }

        if (filteredReceived.isEmpty()) {
            item {
                LiquidGlassCard(cornerRadius = 22.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ms_file_open),
                            contentDescription = null,
                            tint = KinColors.InkMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = if (query.isEmpty()) "No received files yet" else "No matching files",
                            style = MaterialTheme.typography.titleSmall,
                            color = KinColors.InkPrimary
                        )
                        Text(
                            text = "Files shared from your MacBook appear here automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KinColors.InkSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            val rows = filteredReceived.chunked(2)
            items(rows, key = { pair -> pair.joinToString("_") { it.id } }) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    for (record in pair) {
                        ReceivedFileTile(
                            record = record,
                            modifier = Modifier.weight(1f),
                            onClick = { inspectedFile = record }
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DirectSendPeerTile(
    peer: PeerMacDevice,
    isSending: Boolean,
    reducedMotion: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    Column(
        modifier = Modifier
            .width(84.dp)
            .kinPressScale(pressed, reducedMotion)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(modifier = Modifier.size(68.dp), contentAlignment = Alignment.Center) {
            val badgeColors = when {
                peer.connected -> listOf(Color(0xFF6B8BFF), KinColors.Cobalt, KinColors.Indigo)
                else -> listOf(Color(0xFF28324F), Color(0xFF1A2238))
            }
            Box(
                modifier = Modifier
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(Brush.radialGradient(badgeColors))
                    .border(
                        width = 1.dp,
                        color = if (peer.connected) Color.White.copy(alpha = 0.35f) else KinColors.Hairline,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (isSending) R.drawable.ic_ms_computer_arrow_up else R.drawable.ic_ms_computer
                    ),
                    contentDescription = peer.deviceName,
                    tint = if (peer.connected) Color.White else KinColors.InkSecondary,
                    modifier = Modifier.size(28.dp)
                )
            }

            // Connection / Warning dot
            val statusDotColor = when {
                peer.certificateMismatch -> KinColors.Rose
                peer.connected -> KinColors.Emerald
                else -> null
            }
            if (statusDotColor != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(KinColors.Obsidian)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
            }

            // Live Mac Battery Pill
            peer.batteryCharge?.let { charge ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(KinColors.Obsidian.copy(alpha = 0.92f))
                        .border(0.75.dp, KinColors.Hairline, CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "$charge%",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (peer.batteryCharging) KinColors.Emerald else KinColors.InkPrimary
                    )
                }
            }
        }

        Text(
            text = peer.deviceName,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = if (peer.connected) KinColors.InkPrimary else KinColors.InkSecondary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ReceivedFileTile(
    record: ReceivedFileRecord,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isImage = record.mimeType.startsWith("image/")
    val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = record.contentUri, key2 = isImage) {
        if (isImage) {
            value = loadScaledThumbnail(context, record.contentUri)
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter
        ) {
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp)
                    .aspectRatio(0.95f),
                cornerRadius = 20.dp,
                onClick = onClick
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = record.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val ext = record.fileName.substringAfterLast('.', "").uppercase().take(6)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ms_file_open),
                            contentDescription = null,
                            tint = KinColors.InkSecondary,
                            modifier = Modifier.size(34.dp)
                        )
                        if (ext.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = ext,
                                style = MaterialTheme.typography.labelMedium,
                                color = KinColors.InkMuted
                            )
                        }
                    }
                }
            }

            // Overlapping circular Mac icon badge matching mockup
            Box(
                modifier = Modifier
                    .padding(bottom = 0.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(KinColors.Cobalt, KinColors.Indigo)))
                    .border(2.dp, KinColors.Obsidian, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ms_computer),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = record.fileName,
            style = MaterialTheme.typography.titleSmall,
            color = KinColors.InkPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "From ${record.senderDeviceName}",
            style = MaterialTheme.typography.bodySmall,
            color = KinColors.InkSecondary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

private suspend fun loadScaledThumbnail(context: Context, uriString: String): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while ((bounds.outWidth / sample) > 360 || (bounds.outHeight / sample) > 360) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }

private fun openReceivedFile(context: Context, record: ReceivedFileRecord) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(record.contentUri), record.mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Open ${record.fileName}"))
    }.onFailure {
        Toast.makeText(context, "No app found to open ${record.fileName}", Toast.LENGTH_SHORT).show()
    }
}

private fun shareReceivedFile(context: Context, record: ReceivedFileRecord) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = record.mimeType
        putExtra(Intent.EXTRA_STREAM, Uri.parse(record.contentUri))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share ${record.fileName}"))
    }
}

private fun copyRecordToClipboard(context: Context, record: ReceivedFileRecord) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newUri(context.contentResolver, record.fileName, Uri.parse(record.contentUri))
    clipboard.setPrimaryClip(clip)
    Toast.makeText(context, "Copied ${record.fileName}", Toast.LENGTH_SHORT).show()
}
