package com.chillplus.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.chillplus.app.R
import com.chillplus.app.ble.SavedFridge
import com.chillplus.app.ui.theme.BrandBlue

@Composable
fun ConnectScreen(
    saved: SavedFridge?,
    onConnectSaved: () -> Unit,
    onFind: () -> Unit,
    onForget: () -> Unit,
    onDemo: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** e.g. "0.3.2"; with [onCheckUpdates] shows a "Check for updates" link. */
    version: String? = null,
    onCheckUpdates: (() -> Unit)? = null,
) {
    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            AppMark(Modifier.size(104.dp))
            Spacer(Modifier.height(20.dp))
            Text("Chill+", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Control your ENGEL fridge-freezer over Bluetooth.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 320.dp),
            )
            Spacer(Modifier.height(40.dp))
            Column(
                Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (saved != null) {
                    Button(onClick = onConnectSaved, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Connect to ${saved.name}")
                    }
                    OutlinedButton(onClick = onFind, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Find a different fridge")
                    }
                } else {
                    Button(onClick = onFind, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Find my fridge")
                    }
                }
                TextButton(onClick = onDemo) { Text("Try the demo fridge") }
                if (saved != null) {
                    TextButton(onClick = onForget) {
                        Text("Forget ${saved.name}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.weight(1.4f))
            if (version != null && onCheckUpdates != null) {
                TextButton(onClick = onCheckUpdates) {
                    Text("Chill+ $version · Check for updates", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                "Unofficial app. Not made by or affiliated with ENGEL.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun AppMark(modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(28))
            .background(BrandBlue),
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.fillMaxSize())
    }
}
