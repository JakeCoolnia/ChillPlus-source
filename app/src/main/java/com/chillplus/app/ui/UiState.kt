package com.chillplus.app.ui

import com.chillplus.app.ble.FoundDevice
import com.chillplus.app.ble.SavedFridge
import com.chillplus.app.link.LinkState
import com.chillplus.app.link.LogEntry
import com.chillplus.app.link.RestingVoltage
import com.chillplus.app.protocol.BatteryProtection
import com.chillplus.app.protocol.FridgeCommand
import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.TempUnit

enum class Screen { CONNECT, SCAN, DASHBOARD, LOG }

/** Knobs on the simulated fridge, shown on the log screen in demo mode. */
data class DemoState(
    val doorOpen: Boolean = false,
    val onMains: Boolean = false,
    val batteryVolts: Float = 12.8f,
    val pinLocked: Boolean = false,
)

data class ScanState(
    val scanning: Boolean = false,
    val devices: List<FoundDevice> = emptyList(),
    val showAll: Boolean = false,
    val locationOff: Boolean = false,
) {
    val visible: List<FoundDevice> get() = if (showAll) devices else devices.filter { it.looksLikeFridge }

    /**
     * Whether [d] changes what the list shows: a new device, a name appearing, or a signal
     * change of 4 dB or more. Devices advertise many times a second; the rest is noise.
     */
    fun isNews(d: FoundDevice): Boolean {
        val old = devices.firstOrNull { it.address == d.address } ?: return true
        return (old.name == null && d.name != null) ||
            (old.serviceUuids.isEmpty() && d.serviceUuids.isNotEmpty()) ||
            kotlin.math.abs(old.rssi - d.rssi) >= 4
    }

    /** Adds or refreshes a device; fridges first, then strongest signal. */
    fun with(d: FoundDevice): ScanState {
        val others = devices.filterNot { it.address == d.address }
        // Advertising packets and scan responses alternate; keep the name/services from either.
        val merged = devices.firstOrNull { it.address == d.address }?.let { old ->
            d.copy(name = d.name ?: old.name, serviceUuids = d.serviceUuids.ifEmpty { old.serviceUuids })
        } ?: d
        return copy(devices = (others + merged).sortedWith(compareByDescending<FoundDevice> { it.looksLikeFridge }.thenByDescending { it.rssi }))
    }
}

data class UiState(
    val screen: Screen = Screen.CONNECT,
    val savedFridge: SavedFridge? = null,
    val scan: ScanState = ScanState(),
    val deviceName: String = "",
    val address: String? = null,
    val link: LinkState = LinkState.DISCONNECTED,
    /** Exactly what the fridge last reported. */
    val status: FridgeStatus? = null,
    val pending: List<FridgeCommand> = emptyList(),
    /** Set-point the user is tapping toward but hasn't been sent yet. */
    val draftSetTemp: Int? = null,
    val unlocked: Boolean = false,
    /** Real fridges start read-only until the user has checked the readings. */
    val allowChanges: Boolean = false,
    val demo: DemoState? = null,
    /** Battery voltage with the compressor off (the real level), if measured yet. */
    val restingVoltage: RestingVoltage? = null,
    /** When the last status arrived; drives "updated 3 s ago". */
    val lastFrameMillis: Long? = null,
    /** Connected, but the fridge hasn't sent anything for a while: readings may be old. */
    val stale: Boolean = false,
    /** Signal strength in dBm while connected to a real fridge. */
    val rssi: Int? = null,
) {
    /** 0–4 bars, or null when unknown. */
    val signalBars: Int?
        get() = rssi?.let {
            when {
                it >= -65 -> 4
                it >= -75 -> 3
                it >= -85 -> 2
                it >= -92 -> 1
                else -> 0
            }
        }

    /** Weak enough that the link tends to drop (seen around −85 to −92 dBm on a real fridge). */
    val weakSignal: Boolean get() = link == LinkState.CONNECTED && (rssi ?: 0) < WEAK_SIGNAL_DBM

    /** Reported status with unconfirmed changes applied, so controls respond instantly. */
    val shown: FridgeStatus? get() = status?.let { s -> pending.fold(s) { acc, c -> c.preview(acc) } }

    val shownSetTemp: Int? get() = draftSetTemp ?: shown?.setTemp

    val isSending: Boolean get() = pending.isNotEmpty() || draftSetTemp != null

    val needsPin: Boolean get() = status?.hasPin == true && !unlocked

    val isDemo: Boolean get() = demo != null

    val readOnly: Boolean get() = !isDemo && !allowChanges
}

/**
 * Fast-changing connection details, kept apart from [UiState] so a new log line (several a
 * second) doesn't redraw the dashboard. Only the Log screen collects this.
 */
data class Diagnostics(
    val log: List<LogEntry> = emptyList(),
    val framesReceived: Int = 0,
    val droppedFrames: Int = 0,
    val frameIntervalMillis: Long? = null,
    /** Signal strength while connected to a real fridge. */
    val rssi: Int? = null,
)

/** In-app updater state (release builds only). */
sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(
        val version: String,
        val sizeBytes: Long,
        val notes: List<String> = emptyList(),
        /** The user came back from Android's "Install apps" page without allowing Chill+. */
        val installBlocked: Boolean = false,
    ) : UpdateUi
    data class Downloading(val version: String, val progress: Float) : UpdateUi
    /** Handed to Android; waiting for the user to confirm in Android's prompt. */
    data class Installing(val version: String) : UpdateUi
    data class Failed(val message: String) : UpdateUi
}

/** Shown once after the app has been updated to [version]. */
data class WhatsNewUi(val version: String, val notes: List<String>)

data class UpdateSettings(
    /** False for debug builds ("Chill+ dev"), which can't be updated from releases. */
    val supported: Boolean = false,
    val currentVersion: String = "",
    val autoCheck: Boolean = true,
)

const val WEAK_SIGNAL_DBM = -85

/** Everything the dashboard can ask for. Defaults do nothing (handy for previews/tests). */
interface DashboardActions {
    fun changeSetTemp(delta: Int) {}
    fun setPreset(value: Int) {}
    fun setPower(on: Boolean) {}
    fun setUnit(unit: TempUnit) {}
    fun setBatteryProtection(level: BatteryProtection) {}
    fun setBrightness(level: Int) {}
    fun setBuzzer(on: Boolean) {}
    fun openLog() {}
    fun disconnect() {}
    fun reconnect() {}
}

interface DemoActions {
    fun demoSetDoor(open: Boolean) {}
    fun demoSetMains(on: Boolean) {}
    fun demoSetBattery(volts: Float) {}
    fun demoSetPinLock(locked: Boolean) {}
}

object NoActions : DashboardActions, DemoActions

/** One-tap set-points (the official app has a single ~3 °C preset). */
data class Preset(val name: String, val celsius: Int, val fahrenheit: Int) {
    fun value(unit: TempUnit) = if (unit == TempUnit.CELSIUS) celsius else fahrenheit
}

val PRESETS = listOf(
    Preset("Freezer", -18, 0),
    Preset("Fridge", 3, 37),
    Preset("Cool", 8, 46),
)
