package com.chillplus.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Shown over any screen while an update is offered, downloading, installing or failed.
 * [visible] is false once the user has said "Later" (until the next launch or a manual check).
 */
@Composable
fun UpdateDialog(update: UpdateUi, visible: Boolean, onUpdate: () -> Unit, onLater: () -> Unit) {
    if (!visible) return
    when (update) {
        is UpdateUi.Available -> AlertDialog(
            onDismissRequest = onLater,
            title = { Text("Update available") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Chill+ ${update.version} is ready" +
                            (if (update.sizeBytes > 0) " (${sizeText(update.sizeBytes)})" else "") +
                            ". Your fridge and settings are kept. Android will ask you to confirm the update.",
                    )
                    if (update.installBlocked) InstallBlockedHint()
                    if (update.notes.isNotEmpty()) {
                        Text("What's new", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                        NoteList(update.notes)
                    }
                }
            },
            confirmButton = { TextButton(onClick = onUpdate) { Text("Update") } },
            dismissButton = { TextButton(onClick = onLater) { Text("Later") } },
        )
        is UpdateUi.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading ${update.version}…") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(progress = { update.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${(update.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {},
        )
        is UpdateUi.Installing -> AlertDialog(
            onDismissRequest = onLater,
            title = { Text("Installing ${update.version}") },
            text = { Text("Confirm the update in Android's prompt. Chill+ restarts on the new version when it's done.") },
            confirmButton = { TextButton(onClick = onLater) { Text("Hide") } },
        )
        is UpdateUi.Failed -> AlertDialog(
            onDismissRequest = onLater,
            title = { Text("Update didn't finish") },
            text = { Text(update.message) },
            confirmButton = { TextButton(onClick = onLater) { Text("OK") } },
        )
        UpdateUi.Idle, UpdateUi.Checking, UpdateUi.UpToDate -> Unit
    }
}

/**
 * Android's "Install apps" page changed in Android 17: the choice is now "Always allow" or
 * "Ask every time", and only "Always allow" lets Chill+ install its update.
 */
fun installPermissionHint(sdkInt: Int = Build.VERSION.SDK_INT): String =
    if (sdkInt >= ANDROID_17) {
        "Chill+ isn't allowed to install updates yet. Tap Update, choose Always allow on the Install apps page, " +
            "then come back. (Ask every time doesn't let the update through.)"
    } else {
        "Chill+ isn't allowed to install updates yet. Tap Update, turn on Allow from this source, then come back."
    }

private const val ANDROID_17 = 37

@Composable
private fun InstallBlockedHint() {
    Text(
        installPermissionHint(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Shown once after Chill+ has been updated. */
@Composable
fun WhatsNewDialog(whatsNew: WhatsNewUi?, onDismiss: () -> Unit) {
    if (whatsNew == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("What's new in ${whatsNew.version}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { NoteList(whatsNew.notes) }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
    )
}

@Composable
private fun NoteList(notes: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        notes.forEach { note ->
            Row {
                Text("•", modifier = Modifier.width(16.dp).clearAndSetSemantics {})
                Text(note, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** "Updates" card for the Log screen: version, manual check, auto-check switch. */
@Composable
fun UpdatesCard(update: UpdateUi, settings: UpdateSettings, onCheck: () -> Unit, onAutoCheck: (Boolean) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text("Chill+ ${settings.currentVersion}", style = MaterialTheme.typography.bodyMedium)
            if (!settings.supported) {
                Text(
                    "This is a development build; updates come from the developer, not GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Text(
                when (update) {
                    UpdateUi.Checking -> "Checking GitHub…"
                    UpdateUi.UpToDate -> "You're on the latest version."
                    is UpdateUi.Available -> "Version ${update.version} is available."
                    is UpdateUi.Downloading -> "Downloading ${update.version}…"
                    is UpdateUi.Installing -> "Installing ${update.version}…"
                    is UpdateUi.Failed -> update.message
                    UpdateUi.Idle -> "Updates come from the Chill+ page on GitHub."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .toggleable(value = settings.autoCheck, role = Role.Switch, onValueChange = onAutoCheck),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Check automatically", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "About once a day. Only contacts GitHub; nothing about you or your fridge is sent.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = settings.autoCheck, onCheckedChange = null)
            }
            TextButton(onClick = onCheck, enabled = update !is UpdateUi.Checking && update !is UpdateUi.Downloading) {
                Text("Check now")
            }
        }
    }
}

private fun sizeText(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
