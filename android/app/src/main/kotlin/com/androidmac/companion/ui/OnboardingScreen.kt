package com.androidmac.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.androidmac.companion.R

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
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(KinColors.Cobalt, KinColors.Indigo))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_stat_kin),
                    contentDescription = "Kin",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column {
                Text(
                    text = "Kin",
                    style = MaterialTheme.typography.headlineMedium,
                    color = KinColors.InkPrimary
                )
                Text(
                    text = localDeviceName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KinColors.InkSecondary
                )
            }
        }

        LiquidGlassCard(cornerRadius = 24.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "1. Connect on local Wi-Fi",
                    style = MaterialTheme.typography.titleMedium,
                    color = KinColors.InkPrimary
                )
                Text(
                    "Pairing, file transfers, clipboard, and battery status stay directly on your local network with no account required.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KinColors.InkSecondary
                )
                LiquidGlassPill(onClick = onStartLocalLink, tint = KinColors.Cobalt) {
                    Text("Start Local Link", color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        LiquidGlassCard(cornerRadius = 24.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "2. Notification mirroring (optional)",
                    style = MaterialTheme.typography.titleMedium,
                    color = KinColors.InkPrimary
                )
                Text(
                    if (notificationAccessGranted) {
                        "Notification access is granted. Battery and file sharing work regardless."
                    } else {
                        "Grant notification access only if you want to mirror notifications and reply from your Mac."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = KinColors.InkSecondary
                )
                LiquidGlassPill(onClick = onOpenNotificationSettings) {
                    Text(
                        if (notificationAccessGranted) "Review Notification Access" else "Enable Notification Access",
                        color = KinColors.InkPrimary,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        LiquidGlassPill(
            onClick = onContinueToDevices,
            modifier = Modifier.fillMaxWidth(),
            tint = KinColors.Cobalt
        ) {
            Text("Continue to Kin", color = Color.White, style = MaterialTheme.typography.titleSmall)
        }
    }
}
