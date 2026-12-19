package com.chillplus.app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chillplus.app.ble.BlePermissions
import com.chillplus.app.ui.ConnectScreen
import com.chillplus.app.ui.DashboardScreen
import com.chillplus.app.ui.LogScreen
import com.chillplus.app.ui.MainViewModel
import com.chillplus.app.ui.PinDialog
import com.chillplus.app.ui.ScanScreen
import com.chillplus.app.ui.Screen
import com.chillplus.app.ui.UpdateDialog
import com.chillplus.app.ui.UpdateUi
import com.chillplus.app.ui.WhatsNewDialog
import com.chillplus.app.ui.UpdatesCard
import com.chillplus.app.ui.theme.ChillTheme
import com.chillplus.app.update.UpdateInstaller

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Always light icons on the system bars, since the app is always dark.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            ChillTheme { ChillApp() }
        }
    }
}

@Composable
fun ChillApp(vm: MainViewModel = viewModel()) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    // Let go of the fridge a couple of minutes after the app leaves the screen; reconnect on return.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onAppHidden() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.onAppVisible() }

    // Reconnect to the saved fridge straight away on launch (only if nothing needs asking).
    LaunchedEffect(Unit) { vm.autoConnectOnLaunch(BlePermissions.granted(context)) }

    // ---- in-app updates (release builds) ----
    val update by vm.update.collectAsStateWithLifecycle()
    val updateSettings by vm.updateSettings.collectAsStateWithLifecycle()
    val updateDismissed by vm.updateDismissed.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.checkForUpdates(manual = false) }
    // Android needs a one-time "install unknown apps" permission for Chill+ before it can update itself.
    val allowInstalls = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // The hint goes in the update prompt itself: a snackbar would sit behind the dialog.
        if (UpdateInstaller.canInstall(context)) vm.startUpdate() else vm.installPermissionMissing()
    }
    val beginUpdate = {
        if (UpdateInstaller.canInstall(context)) {
            vm.startUpdate()
        } else {
            allowInstalls.launch(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
            )
        }
    }
    UpdateDialog(update, visible = !updateDismissed, onUpdate = beginUpdate, onLater = vm::dismissUpdate)
    val whatsNew by vm.whatsNew.collectAsStateWithLifecycle()
    // An update prompt takes priority; the notes wait until it's gone.
    if (update !is UpdateUi.Available || updateDismissed) WhatsNewDialog(whatsNew, onDismiss = vm::dismissWhatsNew)
    val checkNow = { vm.checkForUpdates(manual = true) }

    // Runs an action once Bluetooth permission is granted and Bluetooth is on,
    // asking for whichever is missing first.
    val gate = remember { BluetoothGate() }
    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) gate.next() else gate.fail { vm.showMessage("Chill+ needs Bluetooth permission to find your fridge") }
    }
    val askEnable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (vm.bluetoothEnabled()) gate.next() else gate.fail { vm.showMessage("Bluetooth is off") }
    }
    gate.step = {
        when {
            !BlePermissions.granted(context) -> askPermissions.launch(BlePermissions.required())
            !vm.bluetoothEnabled() -> askEnable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> gate.finish()
        }
    }

    when (state.screen) {
        Screen.CONNECT -> ConnectScreen(
            saved = state.savedFridge,
            onConnectSaved = { gate.whenReady { vm.connectSaved() } },
            onFind = { gate.whenReady(vm::startScan) },
            onForget = vm::forgetFridge,
            onDemo = vm::startDemo,
            snackbarHostState = snackbar,
            version = updateSettings.currentVersion.takeIf { updateSettings.supported },
            onCheckUpdates = checkNow,
        )
        Screen.SCAN -> {
            BackHandler(onBack = vm::closeScan)
            ScanScreen(
                scan = state.scan,
                onPick = vm::connectTo,
                onRescan = { gate.whenReady(vm::startScan) },
                onShowAll = vm::setShowAllDevices,
                onBack = vm::closeScan,
                snackbarHostState = snackbar,
            )
        }
        Screen.DASHBOARD -> {
            BackHandler(onBack = vm::disconnect)
            DashboardScreen(state, vm, snackbar)
            if (state.needsPin) PinDialog(onSubmit = vm::unlock, onCancel = vm::disconnect)
        }
        Screen.LOG -> {
            BackHandler(onBack = vm::closeLog)
            // Collected only here, so log traffic never redraws the dashboard.
            val diag by vm.diagnostics.collectAsStateWithLifecycle()
            LogScreen(
                state = state,
                diag = diag,
                demo = vm,
                onBack = vm::closeLog,
                onShare = {
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Chill+ log")
                        .putExtra(Intent.EXTRA_TEXT, vm.buildReport())
                    context.startActivity(Intent.createChooser(send, "Share log"))
                },
                onAllowChanges = vm::setAllowChanges,
                updates = { UpdatesCard(update, updateSettings, onCheck = checkNow, onAutoCheck = vm::setAutoUpdateCheck) },
            )
        }
    }
}

/** Tiny state machine for "permission → Bluetooth on → action". */
private class BluetoothGate {
    private var pending: (() -> Unit)? = null
    var step: () -> Unit = {}

    fun whenReady(action: () -> Unit) {
        pending = action
        step()
    }

    fun next() = step()

    fun finish() {
        val action = pending
        pending = null
        action?.invoke()
    }

    fun fail(report: () -> Unit) {
        pending = null
        report()
    }
}
