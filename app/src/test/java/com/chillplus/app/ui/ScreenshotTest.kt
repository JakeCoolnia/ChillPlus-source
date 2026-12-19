package com.chillplus.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.chillplus.app.ble.FoundDevice
import com.chillplus.app.ble.SavedFridge
import com.chillplus.app.link.LinkState
import com.chillplus.app.link.LogEntry
import com.chillplus.app.link.RestingVoltage
import com.chillplus.app.protocol.FrameCodec
import com.chillplus.app.protocol.FrameText
import com.chillplus.app.protocol.FridgeCommand
import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.TempUnit
import com.chillplus.app.protocol.writeChunks
import com.chillplus.app.ui.theme.ChillTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders each screen to a PNG on the JVM (no phone/emulator needed).
 * Record with: gradlew recordRoborazziDebug — images land in app/screenshots/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val status = FridgeStatus(
        powerOn = true, buzzerOn = true, compressorOn = true, doorOpen = false,
        unit = TempUnit.CELSIUS, usbOn = false, pin = 0,
        cabinetTempC = 4, cabinetTempF = 39, voltageTenths = 121,
        setTempC = 3, setTempF = 37, batteryProtectionCode = 2, brightness = 2,
        serialNumber = 42, pcbTemp = 30, subTempC = 4, subTempF = 39,
    )

    // Getters, so "last update" is stamped when each shot is drawn: a slow first test then still shows "live".
    private val dashboard get() = UiState(
        screen = Screen.DASHBOARD,
        deviceName = "Demo fridge",
        link = LinkState.CONNECTED,
        status = status,
        demo = DemoState(),
        restingVoltage = RestingVoltage(127, 0),
        lastFrameMillis = System.currentTimeMillis(),
    )

    /** A real fridge (not the demo) with a good signal. */
    private val real get() = dashboard.copy(demo = null, deviceName = "MT45F-G4", address = "C8:FD:19:00:12:34", allowChanges = true, unlocked = true, rssi = -62)

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent { ChillTheme { content() } }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    @Test
    fun connect() = shot("01-connect") {
        ConnectScreen(saved = null, onConnectSaved = {}, onFind = {}, onForget = {}, onDemo = {})
    }

    @Test
    fun connectSaved() = shot("01b-connect-saved") {
        ConnectScreen(saved = SavedFridge("C8:FD:19:00:12:34", "MT45F-G4"), onConnectSaved = {}, onFind = {}, onForget = {}, onDemo = {})
    }

    @Test
    fun scan() = shot("09-scan") {
        ScanScreen(
            scan = ScanState(scanning = true)
                .with(FoundDevice("C8:FD:19:00:12:34", "MT45F-G4", -58, emptyList()))
                .with(FoundDevice("11:22:33:44:55:66", "JBL Flip 6", -70, emptyList())),
            onPick = {}, onRescan = {}, onShowAll = {}, onBack = {},
        )
    }

    @Test
    fun scanNothing() = shot("10-scan-none") {
        ScanScreen(scan = ScanState(scanning = false), onPick = {}, onRescan = {}, onShowAll = {}, onBack = {})
    }

    @Test
    fun dashboardReadOnly() = shot("11-dashboard-real-read-only") {
        DashboardScreen(real.copy(allowChanges = false), NoActions)
    }

    @Test
    fun logReal() = shot("12-log-real") {
        val log = listOf(
            LogEntry(1_764_600_000_000L, LogEntry.Kind.INFO, "Connecting to MT45F-G4 (C8:FD:19:00:12:34)…"),
            LogEntry(1_764_600_000_900L, LogEntry.Kind.INFO, "Notifications on 0x1002 enabled"),
        ) + FrameCodec.encode(status).writeChunks().mapIndexed { i, c ->
            LogEntry(1_764_600_001_000L + i * 20, LogEntry.Kind.IN, FrameText.describe(c))
        }
        LogScreen(
            dashboard.copy(screen = Screen.LOG, demo = null, deviceName = "MT45J", address = "A1:B2:C3:D4:E5:F6"),
            Diagnostics(log = log, framesReceived = 12, frameIntervalMillis = 1200, rssi = -71),
            NoActions,
            onBack = {},
        )
    }

    @Test
    fun dashboard() = shot("02-dashboard") { DashboardScreen(dashboard, NoActions) }

    @Test
    fun dashboardSendingDoorOpenFreezer() = shot("04-dashboard-freezer-door-open") {
        DashboardScreen(
            dashboard.copy(
                status = status.copy(cabinetTempC = -14, setTempC = -18, doorOpen = true, compressorOn = true, voltageTenths = 106),
                pending = listOf(FridgeCommand.SetTemperature(-16, TempUnit.CELSIUS)),
            ),
            NoActions,
        )
    }

    @Test
    fun dashboardOffOnMains() = shot("05-dashboard-off-mains") {
        DashboardScreen(dashboard.copy(status = status.copy(powerOn = false, compressorOn = false, voltageTenths = 2400, cabinetTempC = 15)), NoActions)
    }

    @Test
    fun reconnecting() = shot("13-dashboard-reconnecting") {
        DashboardScreen(dashboard.copy(link = LinkState.CONNECTING), NoActions)
    }

    @Test
    fun connecting() = shot("06-connecting") {
        DashboardScreen(dashboard.copy(link = LinkState.CONNECTING, status = null), NoActions)
    }

    @Test
    fun log() = shot("07-log") {
        val log = FrameCodec.encode(status).writeChunks().mapIndexed { i, c ->
            LogEntry(1_764_600_000_000L + i * 20, LogEntry.Kind.IN, FrameText.describe(c))
        } + LogEntry(1_764_599_999_000L, LogEntry.Kind.INFO, "Notifications on 0x1002 enabled")
        LogScreen(dashboard.copy(screen = Screen.LOG), Diagnostics(log = log, framesReceived = 12), NoActions, onBack = {})
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun pin() {
        // The dialog is a separate window, so capture the whole screen with the clock paused.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ChillTheme {
                DashboardScreen(dashboard, NoActions)
                PinDialog(onSubmit = { false }, onCancel = {})
            }
        }
        compose.mainClock.advanceTimeBy(500)
        captureScreenRoboImage("screenshots/08-pin.png")
    }

    @Test
    fun stale() = shot("14-dashboard-stale") {
        DashboardScreen(real.copy(stale = true, lastFrameMillis = System.currentTimeMillis() - 25_000), NoActions)
    }

    @Test
    fun weakSignal() = shot("15-dashboard-weak-signal") {
        DashboardScreen(real.copy(rssi = -90), NoActions)
    }

    @Test
    fun largeText() = shot("18-dashboard-large-text") {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f)) {
            DashboardScreen(real, NoActions)
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun dialogShot(name: String, dialog: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ChillTheme {
                DashboardScreen(real, NoActions)
                dialog()
            }
        }
        compose.mainClock.advanceTimeBy(500)
        captureScreenRoboImage("screenshots/$name.png")
    }

    @Test
    fun whatsNew() = dialogShot("16-whats-new") {
        WhatsNewDialog(WhatsNewUi("0.3.3", com.chillplus.app.update.WhatsNew.forVersion("0.3.3")!!), onDismiss = {})
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
    fun updateBlocked() = dialogShot("19-update-install-blocked") {
        UpdateDialog(
            UpdateUi.Available("0.3.4", 1_465_000, listOf("Example: a fix"), installBlocked = true),
            visible = true, onUpdate = {}, onLater = {},
        )
    }

    @Test
    fun updateWithNotes() = dialogShot("17-update-available") {
        UpdateDialog(
            UpdateUi.Available("0.3.4", 9_400_000, listOf("Example: a new feature", "Example: a fix")),
            visible = true, onUpdate = {}, onLater = {},
        )
    }
}
