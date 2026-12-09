package com.chillplus.app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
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
import com.chillplus.app.ui.theme.ChillTheme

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
