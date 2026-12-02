package com.androidmac.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.androidmac.companion.platform.ClipboardAdapter
import com.androidmac.companion.service.CompanionConnectionService
import com.androidmac.companion.service.CompanionNotificationListener
import com.androidmac.companion.ui.AppNotificationChoice
import com.androidmac.companion.ui.CompanionTheme
import com.androidmac.companion.ui.DevicesScreen
import com.androidmac.companion.ui.NotificationFilterScreen
import com.androidmac.companion.ui.OnboardingScreen

private enum class Screen {
    Onboarding,
    Devices,
    NotificationFilters
}

class MainActivity : ComponentActivity() {
    private sealed interface SharedItem {
        data class Text(val value: String) : SharedItem
        data class Files(val uris: List<Uri>) : SharedItem
    }

    private val companionApp get() = application as CompanionApplication
    private var pendingShare by mutableStateOf<SharedItem?>(null)
    private var notificationAccessGranted by mutableStateOf(false)
    private var callPermissionGranted by mutableStateOf(false)

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        handlePickedFiles(uris)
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
                    hasPendingShare = pendingShare != null,
                    openDevices = intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE,
                    installedApps = remember { loadUserApps() },
                    onStartLink = { startLinkWithPermissionCheck() },
                    onStopLink = { CompanionConnectionService.stop(this) },
                    onOpenNotificationSettings = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    onEnableCallAlerts = { callPermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE) },
                    onSendSharedItem = { pendingShare?.let(::sendSharedItem) },
                    onSendClipboard = {
                        val text = ClipboardAdapter.readClipboardText(this)
                        if (text != null) {
                            if (companionApp.backend == null) {
                                repo.setPendingShareSummary("Start the local link to send clipboard text.")
                            } else {
                                companionApp.backend?.sendClipboard(text)
                            }
                        } else {
                            Toast.makeText(this, "Clipboard has no text", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onPickFiles = { filePickerLauncher.launch(arrayOf("*/*")) }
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

    private fun handlePickedFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        sendSharedItem(SharedItem.Files(uris))
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    sendSharedItem(SharedItem.Files(listOf(uri)))
                } else {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    if (!text.isNullOrEmpty()) sendSharedItem(SharedItem.Text(text))
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) sendSharedItem(SharedItem.Files(uris))
            }
        }
    }

    private fun sendSharedItem(item: SharedItem) {
        val backend = companionApp.backend
        val started = when (item) {
            is SharedItem.Text -> backend?.sendClipboard(item.value, explicitShare = true)
            is SharedItem.Files -> backend?.sendFiles(item.uris)
        } == true
        pendingShare = item.takeUnless { started }
        if (backend == null) {
            companionApp.stateRepository.setPendingShareSummary("Start the local link to send the shared item.")
        }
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
}

@Composable
private fun CompanionRoot(
    repo: CompanionStateRepository,
    app: CompanionApplication,
    notificationAccessGranted: Boolean,
    callPermissionGranted: Boolean,
    hasPendingShare: Boolean,
    openDevices: Boolean,
    installedApps: List<AppNotificationChoice>,
    onStartLink: () -> Unit,
    onStopLink: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onEnableCallAlerts: () -> Unit,
    onSendSharedItem: () -> Unit,
    onSendClipboard: () -> Unit,
    onPickFiles: () -> Unit
) {
    val uiState by repo.state.collectAsState()
    var currentScreen by remember { mutableStateOf(if (openDevices) Screen.Devices else Screen.Onboarding) }

    Scaffold { innerPadding ->
        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(innerPadding)) {
            when (currentScreen) {
                Screen.Onboarding -> OnboardingScreen(
                    localDeviceName = uiState.localDeviceName,
                    notificationAccessGranted = notificationAccessGranted,
                    onStartLocalLink = {
                        onStartLink()
                        currentScreen = Screen.Devices
                    },
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onContinueToDevices = { currentScreen = Screen.Devices }
                )
                Screen.Devices -> DevicesScreen(
                    uiState = uiState,
                    onStartLink = onStartLink,
                    onStopLink = onStopLink,
                    onSendClipboard = onSendClipboard,
                    onSendSharedItem = onSendSharedItem.takeIf { hasPendingShare },
                    onPickFiles = onPickFiles,
                    onEnableCallAlerts = onEnableCallAlerts.takeUnless { callPermissionGranted },
                    onOpenNotificationFilters = { currentScreen = Screen.NotificationFilters },
                    onSelectPeer = { peer -> repo.selectPeer(peer.deviceId) },
                    onPairPeer = { peer -> app.backend?.requestPairing(peer.deviceId) },
                    onUnpairPeer = { peer -> app.backend?.unpair(peer.deviceId) },
                    onAcceptPendingPairing = { id -> app.backend?.answerPairing(id, true) },
                    onDeclinePendingPairing = {
                        uiState.pendingPairing?.let { app.backend?.answerPairing(it.deviceId, false) }
                    },
                    onAnswerTransfer = { id, accept -> app.backend?.answerTransfer(id, accept) },
                    onCancelTransfer = { id -> app.backend?.cancelTransfer(id) },
                    onRefreshDiscovery = { app.backend?.refreshDiscovery() },
                    onConnectByAddress = { host -> app.backend?.connectByAddress(host) }
                )
                Screen.NotificationFilters -> NotificationFilterScreen(
                    installedApps = installedApps,
                    allowedPackages = uiState.allowedNotificationPackages,
                    onTogglePackage = { pkg, enabled ->
                        repo.toggleAllowedPackage(pkg, enabled)
                        CompanionNotificationListener.filtersChanged()
                    },
                    onBack = { currentScreen = Screen.Devices }
                )
            }
        }
    }
}
