package com.androidmac.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class AppNotificationChoice(
    val packageName: String,
    val label: String
)

@Composable
fun NotificationFilterScreen(
    installedApps: List<AppNotificationChoice>,
    allowedPackages: Set<String>,
    onTogglePackage: (String, Boolean) -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Notification Apps",
                style = MaterialTheme.typography.titleLarge,
                color = KinColors.InkPrimary
            )
            LiquidGlassPill(onClick = onBack, tint = KinColors.Cobalt) {
                Text("Done", color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }

        Text(
            "Choose the apps whose notifications appear on your Mac.",
            style = MaterialTheme.typography.bodySmall,
            color = KinColors.InkSecondary
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(installedApps, key = { it.packageName }) { app ->
                LiquidGlassCard(cornerRadius = 18.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                app.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = KinColors.InkPrimary
                            )
                            Text(
                                app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = KinColors.InkSecondary
                            )
                        }
                        Switch(
                            checked = allowedPackages.contains(app.packageName),
                            onCheckedChange = { enabled -> onTogglePackage(app.packageName, enabled) },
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
}
