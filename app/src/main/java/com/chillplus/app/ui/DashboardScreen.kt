package com.chillplus.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chillplus.app.link.LinkState
import com.chillplus.app.protocol.BatteryProtection
import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.TempLimits
import com.chillplus.app.protocol.TempUnit
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: UiState,
    actions: DashboardActions,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.deviceName, style = MaterialTheme.typography.titleLarge)
                        ConnectionLabel(state.link)
                    }
                },
                actions = {
                    TextButton(onClick = actions::openLog) { Text("Log") }
                    TextButton(onClick = actions::disconnect) { Text("Disconnect") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val shown = state.shown
        if (shown == null) {
            Waiting(state, actions, Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state.link) {
                LinkState.DISCONNECTED -> DisconnectedBanner(actions)
                LinkState.CONNECTING -> ReconnectingBanner()
                LinkState.CONNECTED -> Unit
            }
            if (state.readOnly) ReadOnlyBanner(actions)
            // Values stay visible while the link is down, but changes can't be sent.
            val enabled = !state.readOnly && state.link == LinkState.CONNECTED
            TemperatureCard(state, shown, actions, enabled)
            StatusTiles(shown)
            ControlsCard(shown, actions, enabled)
            if (state.isDemo) {
                Text(
                    "Demo mode: this is a simulated fridge. Open Log to open the door, run the battery down or add a PIN.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectionLabel(link: LinkState) {
    val (text, color) = when (link) {
        LinkState.CONNECTED -> "Connected" to Color(0xFF2E9D57)
        LinkState.CONNECTING -> "Connecting…" to Color(0xFFE0A100)
        LinkState.DISCONNECTED -> "Disconnected" to MaterialTheme.colorScheme.error
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Waiting(state: UiState, actions: DashboardActions, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.link == LinkState.DISCONNECTED) {
            Text("Couldn't reach ${state.deviceName}", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Button(onClick = actions::reconnect) { Text("Try again") }
        } else {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text(
                if (state.link == LinkState.CONNECTING) "Connecting to ${state.deviceName}…" else "Waiting for the fridge to report in…",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (state.link == LinkState.CONNECTING && !state.isDemo) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Chill+ keeps trying. Make sure the fridge is on, you're within a few metres, and the ENGEL app is closed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun DisconnectedBanner(actions: DashboardActions) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Disconnected. Showing the last values received.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = actions::reconnect) { Text("Reconnect") }
        }
    }
}

@Composable
private fun ReconnectingBanner() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                "Reconnecting… showing the last values received. Move closer if this keeps happening.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ReadOnlyBanner(actions: DashboardActions) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text("Read-only test mode", style = MaterialTheme.typography.titleSmall)
            Text(
                "Chill+ is only listening. Check the readings match the fridge's display, then turn on \"Allow changes\" in Log.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(end = 8.dp),
            )
            TextButton(onClick = actions::openLog, modifier = Modifier.align(Alignment.End)) { Text("Open Log") }
        }
    }
}

// ---- big temperature card -------------------------------------------------------------

@Composable
private fun TemperatureCard(state: UiState, s: FridgeStatus, actions: DashboardActions, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Inside", style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    "${s.cabinetTemp}",
                    fontSize = 88.sp,
                    lineHeight = 92.sp,
                    fontWeight = FontWeight.Light,
                    modifier = Modifier.semantics { contentDescription = "Inside ${s.cabinetTemp} ${s.unit.symbol}" },
                )
                Text(s.unit.symbol, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
            }
            Text(
                when {
                    !s.powerOn -> "Fridge is off"
                    s.compressorOn -> "Cooling"
                    else -> "Holding temperature"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(20.dp))
            if (s.powerOn) {
                SetPointControls(state, s, actions, enabled)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val current = state.shownSetTemp
                    PRESETS.forEach { p ->
                        val v = p.value(s.unit)
                        FilterChip(
                            selected = current == v,
                            onClick = { actions.setPreset(v) },
                            label = { Text("${p.name} $v°") },
                            enabled = enabled,
                        )
                    }
                }
            } else {
                Button(onClick = { actions.setPower(true) }, enabled = enabled) { Text("Turn on") }
            }
        }
    }
}

@Composable
private fun SetPointControls(state: UiState, s: FridgeStatus, actions: DashboardActions, enabled: Boolean) {
    val set = state.shownSetTemp ?: s.setTemp
    val limits = TempLimits.of(s.unit)
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", "Colder", enabled = enabled && set > limits.first) { actions.changeSetTemp(-1) }
        Column(Modifier.width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Set to", style = MaterialTheme.typography.labelMedium)
            Text("$set${s.unit.symbol}", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
            Text(
                if (state.isSending) "Sending…" else " ",
                style = MaterialTheme.typography.labelSmall,
            )
        }
        StepButton("+", "Warmer", enabled = enabled && set < limits.last) { actions.changeSetTemp(1) }
    }
}

@Composable
private fun StepButton(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(60.dp).semantics { contentDescription = label },
    ) {
        Text(symbol, fontSize = 30.sp, fontWeight = FontWeight.Medium)
    }
}

// ---- status tiles ---------------------------------------------------------------------

@Composable
private fun StatusTiles(s: FridgeStatus) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(
                label = "Compressor",
                value = if (s.compressorOn) "Running" else "Idle",
                detail = when {
                    !s.powerOn -> "Fridge is off"
                    s.compressorOn -> "Cooling now"
                    else -> "At temperature"
                },
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "Door",
                value = if (s.doorOpen) "Open" else "Closed",
                detail = if (s.doorOpen) "Close it to save power" else "Sealed",
                alert = s.doorOpen,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(
                label = "Power",
                value = if (s.onMains) "Mains" else String.format(Locale.US, "%.1f V", s.voltage),
                detail = when {
                    s.onMains -> "AC adapter"
                    s.compressorOn -> "Battery · reads low while running"
                    else -> "Battery"
                },
                alert = !s.onMains && s.batteryProtection?.cutoffVolts?.let { s.voltage < it + 0.5 } == true,
                modifier = Modifier.weight(1f),
            )
            val bp = s.batteryProtection
            StatTile(
                label = "Battery protection",
                value = bp?.label ?: "Unknown (${s.batteryProtectionCode})",
                detail = bp?.cutoffVolts?.let { "Turns off below $it V" } ?: "No cut-off",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, detail: String, modifier: Modifier = Modifier, alert: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = if (alert) colors.errorContainer else colors.surfaceContainerHigh,
            contentColor = if (alert) colors.onErrorContainer else colors.onSurface,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (alert) colors.onErrorContainer else colors.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, minLines = 2)
        }
    }
}

// ---- controls -------------------------------------------------------------------------

@Composable
private fun ControlsCard(s: FridgeStatus, actions: DashboardActions, enabled: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            SwitchRow("Power", "Turn the fridge on or off", s.powerOn, enabled, actions::setPower)
            Divider()
            ChoiceRow(
                title = "Units",
                caption = null,
                options = listOf("°C", "°F"),
                selected = if (s.unit == TempUnit.CELSIUS) 0 else 1,
                enabled = enabled,
                onSelect = { actions.setUnit(if (it == 0) TempUnit.CELSIUS else TempUnit.FAHRENHEIT) },
            )
            Divider()
            ChoiceRow(
                title = "Battery protection",
                caption = s.batteryProtection?.cutoffVolts?.let { "Switches the fridge off if the battery drops below $it V" }
                    ?: "Never switches off for low voltage. Risky on a starter battery.",
                options = BatteryProtection.entries.map { it.label },
                selected = BatteryProtection.entries.indexOfFirst { it.code == s.batteryProtectionCode },
                enabled = enabled,
                onSelect = { actions.setBatteryProtection(BatteryProtection.entries[it]) },
            )
            Divider()
            ChoiceRow(
                title = "Display brightness",
                caption = null,
                options = listOf("1", "2", "3", "4"),
                selected = s.brightness,
                enabled = enabled,
                onSelect = actions::setBrightness,
            )
            Divider()
            SwitchRow("Buzzer", "Beep on button presses and alarms", s.buzzerOn, enabled, actions::setBuzzer)
        }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun SwitchRow(title: String, caption: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun ChoiceRow(title: String, caption: String?, options: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, label ->
                SegmentedButton(
                    selected = i == selected,
                    onClick = { onSelect(i) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                ) {
                    Text(label, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
