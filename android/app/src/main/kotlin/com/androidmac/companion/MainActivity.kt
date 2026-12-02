package com.androidmac.companion

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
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
import com.androidmac.companion.platform.ShareTransferAdapter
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingShareIntent(intent)

        val repo = (application as CompanionApplication).stateRepository

        setContent {
            CompanionTheme {
                CompanionRoot(
                    repo = repo,
                    notificationAccessGranted = hasNotificationListenerAccess(),
                    installedApps = remember { loadUserApps() },
                    onStartLink = { startLinkWithPermissionCheck() },
                    onStopLink = { CompanionConnectionService.stop(this) },
                    onOpenNotificationSettings = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    onSendClipboard = {
                        val text = ClipboardAdapter.readClipboardText(this)
                        if (text != null) {
                            repo.setPendingShareSummary("Clipboard ready (${text.length} chars) for paired Mac.")
                            Toast.makeText(this, "Clipboard ready to send", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Clipboard has no text", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onPickFiles = { filePickerLauncher.launch(arrayOf("*/*")) }
                )
            }
        }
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
        val repo = (application as CompanionApplication).stateRepository
        val count = uris.count { ShareTransferAdapter.inspectOutgoingUri(this, it) != null }
        repo.setPendingShareSummary("Selected $count file(s) for transfer.")
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val repo = (application as CompanionApplication).stateRepository
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    repo.setPendingShareSummary("Shared text ready (${sharedText.length} chars) to send to Mac.")
                    return
                }
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    ShareTransferAdapter.inspectOutgoingUri(this, uri)
                    repo.setPendingShareSummary("1 shared file queued for transfer.")
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                val count = uris?.size ?: 0
                if (count > 0) {
                    repo.setPendingShareSummary("$count shared files queued for transfer.")
                }
            }
        }
    }

    private fun hasNotificationListenerAccess(): Boolean {
        return NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    }

    private fun loadUserApps(): List<AppNotificationChoice> {
        val pm = packageManager
        return pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != packageName }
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
    notificationAccessGranted: Boolean,
    installedApps: List<AppNotificationChoice>,
    onStartLink: () -> Unit,
    onStopLink: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSendClipboard: () -> Unit,
    onPickFiles: () -> Unit
) {
    val uiState by repo.state.collectAsState()
    var currentScreen by remember { mutableStateOf(Screen.Onboarding) }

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
                    onPickFiles = onPickFiles,
                    onOpenNotificationFilters = { currentScreen = Screen.NotificationFilters },
                    onPairPeer = { peer ->
                        repo.setPendingPairing(
                            PendingPairingPrompt(
                                deviceId = peer.deviceId,
                                deviceName = peer.deviceName,
                                verificationCode = "Confirm on ${peer.deviceName}"
                            )
                        )
                    },
                    onUnpairPeer = { peer ->
                        repo.markPaired(peer.deviceId, paired = false)
                        CompanionNotificationListener.clearAllHandles()
                    },
                    onAcceptPendingPairing = { deviceId ->
                        repo.markPaired(deviceId, paired = true)
                    },
                    onDeclinePendingPairing = {
                        repo.setPendingPairing(null)
                    }
                )
                Screen.NotificationFilters -> NotificationFilterScreen(
                    installedApps = installedApps,
                    allowedPackages = uiState.allowedNotificationPackages,
                    onTogglePackage = { pkg, enabled -> repo.toggleAllowedPackage(pkg, enabled) },
                    onBack = { currentScreen = Screen.Devices }
                )
            }
        }
    }
}
