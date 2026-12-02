package com.androidmac.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun OnboardingScreen(
    localDeviceName: String,
    notificationAccessGranted: Boolean,
    onStartLocalLink: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onContinueToDevices: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Android–Mac Companion",
            style = MaterialTheme.typography.headlineMedium
        )
        Text(
            text = "Device name: $localDeviceName",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Connect on local Wi-Fi", style = MaterialTheme.typography.titleMedium)
                Text(
                    "All pairing, file transfers, clipboard, and battery status stay on your local network with no account required.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = onStartLocalLink) {
                    Text("Start Local Link")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2. Notification mirroring (optional)", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (notificationAccessGranted) {
                        "Notification access is granted. Battery and file sharing work regardless."
                    } else {
                        "Grant notification access only if you want to mirror notifications and reply from your Mac. Battery and file sharing work without it."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = onOpenNotificationSettings) {
                    Text(if (notificationAccessGranted) "Review Notification Access" else "Enable Notification Access")
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = onContinueToDevices,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Continue to Devices")
        }
    }
}
