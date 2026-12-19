package com.chillplus.app.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chillplus.app.link.LogEntry
import com.chillplus.app.protocol.FridgeStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Raw Bluetooth traffic + decoded fields, for checking the protocol on real hardware. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(
    state: UiState,
    diag: Diagnostics,
    demo: DemoActions,
    onBack: () -> Unit,
    onShare: () -> Unit = {},
    onAllowChanges: (Boolean) -> Unit = {},
    updates: @Composable () -> Unit = {},
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Log") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = { TextButton(onClick = onShare) { Text("Share") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.isDemo) {
                state.demo?.let { d -> item { DemoCard(d, demo) } }
            } else {
                item { TestingCard(state, diag, onAllowChanges) }
            }
            item { StatusCard(state.status, diag.framesReceived) }
            item { updates() }
            item {
                Text(
                    "Traffic, newest first (← from fridge, → to fridge)",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(diag.log.asReversed()) { e ->
                val colors = MaterialTheme.colorScheme
                Text(
                    "${timeFormat.format(Date(e.timeMillis))} ${arrow(e.kind)} ${e.text}",
                    fontFamily = if (e.kind == LogEntry.Kind.INFO) FontFamily.Default else FontFamily.Monospace,
                    fontStyle = if (e.kind == LogEntry.Kind.INFO) FontStyle.Italic else FontStyle.Normal,
                    fontSize = if (e.kind == LogEntry.Kind.INFO) 13.sp else 11.sp,
                    lineHeight = 15.sp,
                    color = when (e.kind) {
                        LogEntry.Kind.OUT -> colors.primary
                        LogEntry.Kind.INFO -> colors.onSurfaceVariant
                        LogEntry.Kind.IN -> colors.onSurface
                    },
                )
            }
        }
    }
}

private fun arrow(kind: LogEntry.Kind) = when (kind) {
    LogEntry.Kind.IN -> "←"
    LogEntry.Kind.OUT -> "→"
    LogEntry.Kind.INFO -> "•"
}

@Composable
private fun TestingCard(state: UiState, diag: Diagnostics, onAllowChanges: (Boolean) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Connection", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text("${state.deviceName} · ${state.address ?: "?"}", style = MaterialTheme.typography.bodySmall)
            val interval = diag.frameIntervalMillis?.let { String.format(Locale.US, "every %.1f s", it / 1000.0) } ?: "timing not known yet"
            Text(
                "${diag.framesReceived} status frames received, $interval, ${diag.droppedFrames} dropped",
                style = MaterialTheme.typography.bodyMedium,
            )
            diag.rssi?.let { r ->
                val quality = when {
                    r >= -65 -> "strong"
                    r >= -80 -> "OK"
                    else -> "weak, move the phone closer"
                }
                Text("Signal: $r dBm ($quality)", style = MaterialTheme.typography.bodyMedium)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .toggleable(value = state.allowChanges, role = Role.Switch, onValueChange = onAllowChanges),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Allow changes", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Lets Chill+ change settings on this fridge. Remembered for next time.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = state.allowChanges, onCheckedChange = null)
            }
        }
    }
}

@Composable
private fun DemoCard(d: DemoState, demo: DemoActions) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Demo controls", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(
                "These change the simulated fridge, not the app.",
                style = MaterialTheme.typography.bodySmall,
            )
            KnobRow("Door open", d.doorOpen, demo::demoSetDoor)
            KnobRow("On mains power", d.onMains, demo::demoSetMains)
            KnobRow("Lock with PIN 1234", d.pinLocked, demo::demoSetPinLock)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Battery: ${"%.1f".format(Locale.US, d.batteryVolts)} V",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { demo.demoSetBattery((d.batteryVolts - 0.5f).coerceAtLeast(9f)) }, enabled = !d.onMains) {
                    Text("−0.5 V")
                }
                TextButton(onClick = { demo.demoSetBattery((d.batteryVolts + 0.5f).coerceAtMost(14.5f)) }, enabled = !d.onMains) {
                    Text("+0.5 V")
                }
            }
        }
    }
}

@Composable
private fun KnobRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun StatusCard(s: FridgeStatus?, frames: Int) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Last status ($frames frames received)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (s == null) {
                Text("Nothing received yet.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            val rows = listOf(
                "Power" to s.powerOn.onOff(),
                "Compressor" to s.compressorOn.onOff(),
                "Door" to if (s.doorOpen) "open" else "closed",
                "Units" to s.unit.symbol,
                "Inside" to "${s.cabinetTempC} °C / ${s.cabinetTempF} °F",
                "Set-point" to "${s.setTempC} °C / ${s.setTempF} °F",
                "Voltage" to "${s.voltageTenths / 10.0} V" + if (s.onMains) " (mains)" else "",
                "Battery protection" to "${s.batteryProtectionCode} (${s.batteryProtection?.label ?: "?"})",
                "Brightness" to "${s.brightness}",
                "Buzzer" to s.buzzerOn.onOff(),
                "USB" to s.usbOn.onOff(),
                "PIN" to if (s.hasPin) "set" else "none",
                "Serial" to "${s.serialNumber}",
                "PCB temp" to "${s.pcbTemp}",
                "Second sensor" to "${s.subTempC} °C / ${s.subTempF} °F",
            )
            rows.forEach { (k, v) ->
                Row {
                    Text(k, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(v, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun Boolean.onOff() = if (this) "on" else "off"
