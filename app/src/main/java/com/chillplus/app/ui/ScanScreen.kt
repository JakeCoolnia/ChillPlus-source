package com.chillplus.app.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chillplus.app.ble.FoundDevice

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    scan: ScanState,
    onPick: (FoundDevice) -> Unit,
    onRescan: () -> Unit,
    onShowAll: (Boolean) -> Unit,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Find my fridge") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (scan.scanning) {
                        CircularProgressIndicator(Modifier.padding(end = 16.dp).size(22.dp), strokeWidth = 2.5.dp)
                    } else {
                        TextButton(onClick = onRescan) { Text("Scan again") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val list = scan.visible
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    if (scan.scanning) "Looking for fridges nearby…" else "Scan finished. Tap your fridge to connect.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            if (scan.locationOff) {
                item {
                    Hint(
                        "Location is switched off",
                        "Android 11 and older won't show Bluetooth devices while Location is off. Turn it on in quick settings, then scan again.",
                        alert = true,
                    )
                }
            }
            items(list, key = { it.address }) { d -> DeviceRow(d, onPick) }
            if (!scan.scanning && list.isEmpty()) {
                item {
                    Hint(
                        "No fridge found",
                        "• Make sure the fridge is switched on.\n" +
                            "• Close the ENGEL app, since the fridge talks to one phone at a time.\n" +
                            "• Move closer: Bluetooth range is only a few metres.\n" +
                            "• Turn on \"Show all Bluetooth devices\" in case your fridge uses a different name.",
                    )
                }
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .toggleable(value = scan.showAll, role = Role.Switch, onValueChange = onShowAll),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Show all Bluetooth devices", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Normally only ENGEL-style names like MT45F or MT45J are shown (${scan.devices.size} devices seen)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = scan.showAll, onCheckedChange = null)
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(d: FoundDevice, onPick: (FoundDevice) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = { onPick(d) },
        colors = CardDefaults.cardColors(
            containerColor = if (d.looksLikeFridge) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = if (d.looksLikeFridge) colors.onPrimaryContainer else colors.onSurface,
        ),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name ?: "Unnamed device", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(d.address, style = MaterialTheme.typography.bodySmall)
                if (d.looksLikeFridge) Text("Looks like an ENGEL fridge", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(signalLabel(d.rssi), style = MaterialTheme.typography.labelLarge)
                Text("${d.rssi} dBm", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun signalLabel(rssi: Int) = when {
    rssi >= -60 -> "Strong"
    rssi >= -75 -> "Good"
    rssi >= -88 -> "Weak"
    else -> "Very weak"
}

@Composable
private fun Hint(title: String, body: String, alert: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (alert) colors.errorContainer else colors.surfaceContainer,
            contentColor = if (alert) colors.onErrorContainer else colors.onSurface,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
