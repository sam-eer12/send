package com.androidmac.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.androidmac.companion.platform.ClipboardAdapter
import com.androidmac.companion.platform.DirectShareShortcuts
import com.androidmac.companion.service.CompanionConnectionService
import com.androidmac.companion.service.CompanionNotificationListener
import com.androidmac.companion.ui.AppNotificationChoice
import com.androidmac.companion.ui.CompanionTheme
import com.androidmac.companion.ui.HomeScreen
import com.androidmac.companion.ui.KinLiquidScaffold
import com.androidmac.companion.ui.KinMotion
import com.androidmac.companion.ui.NotificationFilterScreen
import com.androidmac.companion.ui.OnboardingScreen
import com.androidmac.companion.ui.SettingsScreen
import com.androidmac.companion.ui.rememberReducedMotion

private enum class Screen {
    Onboarding,
    Home,
    Settings,
    NotificationFilters
}

class MainActivity : ComponentActivity() {
    private sealed interface SharedItem {
        val targetPeerId: String?

        data class Text(val value: String, override val targetPeerId: String?) : SharedItem
        data class Files(val uris: List<Uri>, override val targetPeerId: String?) : SharedItem
    }

    private val companionApp get() = application as CompanionApplication
    private var pendingShare by mutableStateOf<SharedItem?>(null)
    private var notificationAccessGranted by mutableStateOf(false)
    private var callPermissionGranted by mutableStateOf(false)
    private var filePickerTargetPeerId: String? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        handlePickedFiles(uris, filePickerTargetPeerId)
        filePickerTargetPeerId = null
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        CompanionConnectionService.start(this)
    }

    private val callPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        callPermissionGranted = granted
        if (granted && companionApp.backend != null) CompanionConnectionService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIncomingShareIntent(intent)

        val repo = companionApp.stateRepository

        setContent {
            CompanionTheme {
                CompanionRoot(
                    repo = repo,
                    app = companionApp,
                    notificationAccessGranted = notificationAccessGranted,
                    callPermissionGranted = callPermissionGranted,
                    pendingShare = pendingShare,
                    openHome = repo.state.value.hasCompletedOnboarding ||
                        intent.action == Intent.ACTION_SEND ||
                        intent.action == Intent.ACTION_SEND_MULTIPLE,
                    installedApps = remember { loadUserApps() },
                    onStartLink = { startLinkWithPermissionCheck() },
                    onStopLink = { CompanionConnectionService.stop(this) },
                    onOpenNotificationSettings = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    onEnableCallAlerts = { callPermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE) },
                    onSendSharedItem = { pendingShare?.let(::sendSharedItem) },
                    onSendSharedItemToPeer = { peerId ->
                        repo.selectPeer(peerId)
                        val retargeted = when (val current = pendingShare) {
                            is SharedItem.Text -> current.copy(targetPeerId = peerId)
                            is SharedItem.Files -> current.copy(targetPeerId = peerId)
                            null -> null
                        }
                        if (retargeted != null) {
                            pendingShare = retargeted
                            sendSharedItem(retargeted)
                        }
                    },
                    onSendClipboard = { targetPeerId ->
                        val text = ClipboardAdapter.readClipboardText(this)
                        if (text != null) {
                            if (companionApp.backend == null) {
                                repo.setPendingShareSummary("Start the local link to send clipboard text.")
                            } else {
                                companionApp.backend?.sendClipboard(text, targetPeerId = targetPeerId)
                            }
                        } else {
                            Toast.makeText(this, "Clipboard has no text", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onPickFilesForPeer = { targetPeerId ->
                        if (targetPeerId != null) repo.selectPeer(targetPeerId)
                        filePickerTargetPeerId = targetPeerId
                        filePickerLauncher.launch(arrayOf("*/*"))
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        notificationAccessGranted = hasNotificationListenerAccess()
        callPermissionGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun startLinkWithPermissionCheck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        CompanionConnectionService.start(this)
    }

    private fun handlePickedFiles(uris: List<Uri>, targetPeerId: String?) {
        if (uris.isEmpty()) return
        sendSharedItem(SharedItem.Files(uris, targetPeerId))
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val targetPeerId = intent.getStringExtra(DirectShareShortcuts.EXTRA_TARGET_PEER_ID)
            ?: DirectShareShortcuts.peerIdFromShortcutId(
                intent.getStringExtra("android.intent.extra.shortcut.ID")
            )
        if (targetPeerId != null) {
            companionApp.stateRepository.selectPeer(targetPeerId)
        }

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    sendSharedItem(SharedItem.Files(listOf(uri), targetPeerId))
                } else {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    if (!text.isNullOrEmpty()) sendSharedItem(SharedItem.Text(text, targetPeerId))
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) sendSharedItem(SharedItem.Files(uris, targetPeerId))
            }
        }
    }

    private fun sendSharedItem(item: SharedItem) {
        val backend = companionApp.backend
        if (backend == null) {
            pendingShare = item
            val targetName = item.targetPeerId?.let { id ->
                companionApp.stateRepository.state.value.peers.firstOrNull { it.deviceId == id }?.deviceName
            }
            companionApp.stateRepository.setPendingShareSummary(
                if (targetName != null) "Connecting to $targetName…"
                else "Connecting local link to send…"
            )
            CompanionConnectionService.start(this)
            return
        }

        val started = when (item) {
            is SharedItem.Text -> backend.sendClipboard(item.value, explicitShare = true, targetPeerId = item.targetPeerId)
            is SharedItem.Files -> backend.sendFiles(item.uris, targetPeerId = item.targetPeerId)
        }
        pendingShare = item.takeUnless { started }
    }

    private fun hasNotificationListenerAccess(): Boolean {
        return NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    }

    private fun loadUserApps(): List<AppNotificationChoice> {
        val pm = packageManager
        val launchers = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launchers, 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != packageName }
            .distinctBy { it.packageName }
            .map { info ->
                AppNotificationChoice(
                    packageName = info.packageName,
                    label = pm.getApplicationLabel(info).toString()
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    @Composable
    private fun CompanionRoot(
        repo: CompanionStateRepository,
        app: CompanionApplication,
        notificationAccessGranted: Boolean,
        callPermissionGranted: Boolean,
        pendingShare: SharedItem?,
        openHome: Boolean,
        installedApps: List<AppNotificationChoice>,
        onStartLink: () -> Unit,
        onStopLink: () -> Unit,
        onOpenNotificationSettings: () -> Unit,
        onEnableCallAlerts: () -> Unit,
        onSendSharedItem: () -> Unit,
        onSendSharedItemToPeer: (String) -> Unit,
        onSendClipboard: (String?) -> Unit,
        onPickFilesForPeer: (String?) -> Unit
    ) {
        val uiState by repo.state.collectAsState()
        val reducedMotion = rememberReducedMotion()
        var currentScreen by remember { mutableStateOf(if (openHome) Screen.Home else Screen.Onboarding) }

        // Auto-dispatch pending share item as soon as target paired Mac connects.
        LaunchedEffect(pendingShare, uiState.peers, uiState.serviceState) {
            val item = pendingShare ?: return@LaunchedEffect
            val targetReady = if (item.targetPeerId != null) {
                uiState.peers.any { it.deviceId == item.targetPeerId && it.paired && it.connected }
            } else {
                uiState.peers.any { it.paired && it.connected }
            }
            if (targetReady && app.backend != null) {
                onSendSharedItem()
            }
        }

        KinLiquidScaffold {
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(KinMotion.easeOutSpec(120)) togetherWith fadeOut(KinMotion.easeOutSpec(120))
                    } else {
                        (fadeIn(KinMotion.easeOutSpec(KinMotion.POPOVER_MS)) +
                            scaleIn(initialScale = 0.97f, animationSpec = KinMotion.easeOutSpec(KinMotion.POPOVER_MS)))
                            .togetherWith(fadeOut(KinMotion.easeOutSpec(140)))
                    }
                },
                label = "screenTransition"
            ) { screen ->
                when (screen) {
                    Screen.Onboarding -> OnboardingScreen(
                        localDeviceName = uiState.localDeviceName,
                        notificationAccessGranted = notificationAccessGranted,
                        onStartLocalLink = {
                            repo.setHasCompletedOnboarding(true)
                            onStartLink()
                            currentScreen = Screen.Home
                        },
                        onOpenNotificationSettings = onOpenNotificationSettings,
                        onContinueToDevices = {
                            repo.setHasCompletedOnboarding(true)
                            currentScreen = Screen.Home
                        }
                    )
                    Screen.Home -> HomeScreen(
                        uiState = uiState,
                        hasPendingShare = pendingShare != null,
                        onStartLink = onStartLink,
                        onStopLink = onStopLink,
                        onSendClipboard = onSendClipboard,
                        onSendSharedItem = onSendSharedItem,
                        onSendSharedItemToPeer = onSendSharedItemToPeer,
                        onPickFilesForPeer = onPickFilesForPeer,
                        onPairPeer = { peer -> app.backend?.requestPairing(peer.deviceId) },
                        onUnpairPeer = { peer -> app.backend?.unpair(peer.deviceId) },
                        onAcceptPendingPairing = { id -> app.backend?.answerPairing(id, true) },
                        onDeclinePendingPairing = {
                            uiState.pendingPairing?.let { app.backend?.answerPairing(it.deviceId, false) }
                        },
                        onAnswerTransfer = { id, accept -> app.backend?.answerTransfer(id, accept) },
                        onCancelTransfer = { id -> app.backend?.cancelTransfer(id) },
                        onRefreshDiscovery = { app.backend?.refreshDiscovery() },
                        onConnectByAddress = { host -> app.backend?.connectByAddress(host) },
                        onOpenSettings = { currentScreen = Screen.Settings },
                        onDismissStatusSummary = { repo.setPendingShareSummary(null) },
                        onRemoveReceivedFile = { id -> repo.removeReceivedFile(id) }
                    )
                    Screen.Settings -> SettingsScreen(
                        uiState = uiState,
                        notificationAccessGranted = notificationAccessGranted,
                        callPermissionGranted = callPermissionGranted,
                        onBack = { currentScreen = Screen.Home },
                        onStartLink = onStartLink,
                        onStopLink = onStopLink,
                        onToggleAutoAccept = { enabled -> repo.setAutoAcceptFromPaired(enabled) },
                        onOpenNotificationFilters = { currentScreen = Screen.NotificationFilters },
                        onOpenNotificationSettings = onOpenNotificationSettings,
                        onEnableCallAlerts = onEnableCallAlerts,
                        onConnectByAddress = { host -> app.backend?.connectByAddress(host) },
                        onUnpairPeer = { peer -> app.backend?.unpair(peer.deviceId) }
                    )
                    Screen.NotificationFilters -> NotificationFilterScreen(
                        installedApps = installedApps,
                        allowedPackages = uiState.allowedNotificationPackages,
                        onTogglePackage = { pkg, enabled ->
                            repo.toggleAllowedPackage(pkg, enabled)
                            CompanionNotificationListener.filtersChanged()
                        },
                        onBack = { currentScreen = Screen.Settings }
                    )
                }
            }
        }
    }
}
