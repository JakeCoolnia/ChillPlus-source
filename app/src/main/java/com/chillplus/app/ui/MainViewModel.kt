package com.chillplus.app.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chillplus.app.ble.BleFridgeLink
import com.chillplus.app.ble.BlePermissions
import com.chillplus.app.ble.FoundDevice
import com.chillplus.app.ble.FridgePrefs
import com.chillplus.app.ble.FridgeScanner
import com.chillplus.app.ble.SavedFridge
import com.chillplus.app.link.FakeFridge
import com.chillplus.app.link.FakeFridgeLink
import com.chillplus.app.link.FridgeLink
import com.chillplus.app.link.FridgeSession
import com.chillplus.app.protocol.BatteryProtection
import com.chillplus.app.protocol.FrameText
import com.chillplus.app.protocol.FridgeCommand
import com.chillplus.app.protocol.TempLimits
import com.chillplus.app.protocol.TempUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainViewModel(app: Application) : AndroidViewModel(app), DashboardActions, DemoActions {

    private val scanner = FridgeScanner(app)
    private val prefs = FridgePrefs(app)

    private val _ui = MutableStateFlow(UiState(savedFridge = prefs.saved))
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _diagnostics = MutableStateFlow(Diagnostics())
    /** Log and link stats; only the Log screen collects this. */
    val diagnostics: StateFlow<Diagnostics> = _diagnostics.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var session: FridgeSession? = null
    private var sessionJob: Job? = null
    private var demoFridge: FakeFridge? = null
    private var scanJob: Job? = null

    private var tempJob: Job? = null
    private var tempInFlight = false

    /** PIN the user last unlocked this fridge with (the fridge broadcasts it anyway). */
    private var rememberedPin: Int? = null

    private var backgroundJob: Job? = null
    private var pausedInBackground = false
    private var autoConnectTried = false

    /** Mirror the log to logcat only in debug builds. */
    private val debuggable = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun showMessage(text: String) {
        _messages.tryEmit(text)
    }

    fun bluetoothEnabled(): Boolean = scanner.isEnabled

    // ---- scanning -----------------------------------------------------------------------

    fun startScan() {
        scanJob?.cancel()
        _ui.update {
            it.copy(
                screen = Screen.SCAN,
                scan = it.scan.copy(scanning = true, devices = emptyList(), locationOff = BlePermissions.locationNeededButOff(getApplication())),
            )
        }
        scanJob = viewModelScope.launch {
            try {
                withTimeout(SCAN_MILLIS) {
                    // Devices advertise many times a second; only redraw for real changes.
                    scanner.scan().collect { d ->
                        if (_ui.value.scan.isNews(d)) _ui.update { u -> u.copy(scan = u.scan.with(d)) }
                    }
                }
            } catch (e: CancellationException) {
                // timeout or stopped by the user
            } catch (e: Exception) {
                showMessage(e.message ?: "Bluetooth scan failed")
            } finally {
                _ui.update { it.copy(scan = it.scan.copy(scanning = false)) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
    }

    fun closeScan() {
        stopScan()
        _ui.update { it.copy(screen = Screen.CONNECT) }
    }

    fun setShowAllDevices(on: Boolean) = _ui.update { it.copy(scan = it.scan.copy(showAll = on)) }

    // ---- connecting ---------------------------------------------------------------------

    fun connectTo(device: FoundDevice) {
        stopScan()
        val saved = SavedFridge(device.address, device.name ?: "Fridge")
        prefs.saved = saved
        connectSaved(saved)
    }

    fun connectSaved(saved: SavedFridge? = prefs.saved) {
        if (saved == null) return
        val device = scanner.remoteDevice(saved.address)
        if (device == null) {
            showMessage("Bluetooth isn't available on this phone")
            return
        }
        open(BleFridgeLink(getApplication(), device, saved.name, viewModelScope), demo = null)
    }

    fun forgetFridge() {
        prefs.saved = null
        _ui.update { it.copy(savedFridge = null) }
    }

    /**
     * Called once when the app opens: reconnect to the saved fridge straight away if
     * permissions are already granted and Bluetooth is on.
     */
    fun autoConnectOnLaunch(permissionsGranted: Boolean) {
        if (autoConnectTried) return
        autoConnectTried = true
        if (permissionsGranted && scanner.isEnabled && _ui.value.screen == Screen.CONNECT) connectSaved()
    }

    fun startDemo() {
        val link = FakeFridgeLink(viewModelScope)
        demoFridge = link.fridge
        open(link, DemoState(batteryVolts = link.fridge.batteryVolts.toFloat()))
    }

    private fun open(link: FridgeLink, demo: DemoState?) {
        closeSession()
        val sink: (String) -> Unit = if (debuggable) ({ android.util.Log.d("ChillPlus", it) }) else ({})
        val s = FridgeSession(link, viewModelScope, logSink = sink)
        session = s
        if (demo == null) demoFridge = null
        val address = link.address
        rememberedPin = address?.let { prefs.pinFor(it) }
        _diagnostics.value = Diagnostics()
        _ui.value = UiState(
            screen = Screen.DASHBOARD,
            savedFridge = prefs.saved,
            deviceName = link.name,
            address = address,
            allowChanges = address?.let { prefs.allowChangesFor(it) } ?: false,
            demo = demo,
        )
        sessionJob = viewModelScope.launch {
            launch {
                combine(s.state, s.status, s.pending) { st, status, pending -> Triple(st, status, pending) }
                    .collect { (st, status, pending) ->
                        _ui.update { settleDraft(autoUnlock(it.copy(link = st, status = status, pending = pending))) }
                    }
            }
            launch {
                combine(s.log, s.framesReceived, s.droppedFrames, s.frameIntervalMillis, link.rssi ?: flowOf(null)) { log, frames, dropped, interval, rssi ->
                    Diagnostics(log, frames, dropped, interval, rssi)
                }.collect { _diagnostics.value = it }
            }
            launch { s.events.collect { _messages.emit(it) } }
            s.connect()
        }
    }

    /** Skips the PIN prompt when the fridge still reports the PIN the user unlocked it with. */
    private fun autoUnlock(u: UiState): UiState {
        val status = u.status ?: return u
        return if (!u.unlocked && status.hasPin && status.pin == rememberedPin) u.copy(unlocked = true) else u
    }

    override fun reconnect() {
        val s = session ?: return
        viewModelScope.launch { s.connect() }
    }

    override fun disconnect() {
        closeSession()
        _ui.value = UiState(savedFridge = prefs.saved)
    }

    private fun closeSession() {
        tempJob?.cancel()
        tempInFlight = false
        backgroundJob?.cancel()
        pausedInBackground = false
        sessionJob?.cancel()
        session?.let { old -> viewModelScope.launch { old.shutdown() } }
        session = null
        demoFridge = null
    }

    // ---- app in background ------------------------------------------------------------

    /**
     * The app went off screen. Keep the fridge connected for a couple of minutes (quick
     * app switches), then let go so Bluetooth, signal polling and the reconnect loop don't
     * drain the battery. Background monitoring with alerts is a later milestone.
     */
    fun onAppHidden() {
        val s = session ?: return
        if (_ui.value.isDemo) return
        backgroundJob?.cancel()
        backgroundJob = viewModelScope.launch {
            delay(BACKGROUND_GRACE_MILLIS)
            pausedInBackground = true
            s.disconnect()
        }
    }

    /** The app is back on screen: reconnect if we let go while it was hidden. */
    fun onAppVisible() {
        backgroundJob?.cancel()
        backgroundJob = null
        if (pausedInBackground) {
            pausedInBackground = false
            reconnect()
        }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here, so free the Bluetooth connection directly.
        session?.let {
            it.close()
            it.link.release()
        }
        session = null
    }

    // ---- dashboard ----------------------------------------------------------------------

    private fun blockedByReadOnly(): Boolean {
        if (!_ui.value.readOnly) return false
        showMessage("Read-only test mode: turn on \"Allow changes\" in Log first")
        return true
    }

    override fun changeSetTemp(delta: Int) {
        if (blockedByReadOnly()) return
        val shown = _ui.value.shown ?: return
        if (!shown.powerOn) return
        val start = _ui.value.draftSetTemp ?: shown.setTemp
        val next = (start + delta).coerceIn(TempLimits.of(shown.unit))
        scheduleTemp(next, shown.unit, TEMP_DEBOUNCE_MILLIS)
    }

    override fun setPreset(value: Int) {
        if (blockedByReadOnly()) return
        val shown = _ui.value.shown ?: return
        scheduleTemp(value.coerceIn(TempLimits.of(shown.unit)), shown.unit, 0)
    }

    /** Taps update the draft at once; the command goes out after a short pause. */
    private fun scheduleTemp(value: Int, unit: TempUnit, waitMillis: Long) {
        _ui.update { it.copy(draftSetTemp = value) }
        tempJob?.cancel()
        tempInFlight = true
        tempJob = viewModelScope.launch {
            delay(waitMillis)
            val sent = session?.send(FridgeCommand.SetTemperature(value, unit)) == true
            tempInFlight = false
            _ui.update { if (sent) settleDraft(it) else it.copy(draftSetTemp = null) }
        }
    }

    /** Drops the draft once nothing about the set-point is still on its way. */
    private fun settleDraft(u: UiState): UiState =
        if (u.draftSetTemp != null && !tempInFlight && u.pending.none { it is FridgeCommand.SetTemperature }) {
            u.copy(draftSetTemp = null)
        } else u

    override fun setPower(on: Boolean) = send(FridgeCommand.SetPower(on))

    override fun setUnit(unit: TempUnit) {
        if (blockedByReadOnly()) return
        tempJob?.cancel()
        tempInFlight = false
        _ui.update { it.copy(draftSetTemp = null) }
        send(FridgeCommand.SetUnit(unit))
    }

    override fun setBatteryProtection(level: BatteryProtection) = send(FridgeCommand.SetBatteryProtection(level))

    override fun setBrightness(level: Int) = send(FridgeCommand.SetBrightness(level))

    override fun setBuzzer(on: Boolean) = send(FridgeCommand.SetBuzzer(on))

    private fun send(command: FridgeCommand) {
        if (blockedByReadOnly()) return
        val s = session ?: return
        viewModelScope.launch { s.send(command) }
    }

    /** Remembered per fridge, so a checked fridge doesn't start read-only every time. */
    fun setAllowChanges(on: Boolean) {
        _ui.value.address?.let { prefs.setAllowChanges(it, on) }
        _ui.update { it.copy(allowChanges = on) }
    }

    /** Checks the PIN the fridge reports. Returns false if it's wrong. */
    fun unlock(pin: String): Boolean {
        val expected = _ui.value.status?.pin ?: return false
        if (pin.toIntOrNull() != expected) return false
        rememberedPin = expected
        _ui.value.address?.let { prefs.setPin(it, expected) }
        _ui.update { it.copy(unlocked = true) }
        return true
    }

    override fun openLog() = _ui.update { it.copy(screen = Screen.LOG) }

    fun closeLog() = _ui.update { it.copy(screen = Screen.DASHBOARD) }

    /** Plain-text report of what the fridge sent, for checking the protocol. */
    fun buildReport(): String = buildString {
        val u = _ui.value
        val d = _diagnostics.value
        val app = getApplication<Application>()
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        appendLine("Chill+ $version log")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Fridge: ${u.deviceName} ${u.address ?: "(demo)"}, link ${u.link}, signal ${d.rssi ?: "?"} dBm")
        appendLine("Frames: ${d.framesReceived} received, ${d.droppedFrames} dropped, every ~${d.frameIntervalMillis ?: "?"} ms")
        session?.lastFrameBytes?.let { appendLine("Last frame: ${maskPin(FrameText.describe(it))}") }
        // The PIN is left out on purpose: reports get pasted into chats and issue trackers.
        appendLine("Decoded: ${u.status?.copy(pin = if (u.status.hasPin) -1 else 0)}")
        appendLine()
        d.log.forEach { e ->
            val dir = when (e.kind) {
                com.chillplus.app.link.LogEntry.Kind.IN -> "<-"
                com.chillplus.app.link.LogEntry.Kind.OUT -> "->"
                com.chillplus.app.link.LogEntry.Kind.INFO -> "**"
            }
            appendLine("${time.format(Date(e.timeMillis))} $dir ${maskPin(e.text)}")
        }
    }

    // ---- demo knobs ---------------------------------------------------------------------

    private fun updateDemo(change: (FakeFridge, DemoState) -> DemoState) {
        val fridge = demoFridge ?: return
        _ui.update { u -> u.demo?.let { u.copy(demo = change(fridge, it)) } ?: u }
    }

    override fun demoSetDoor(open: Boolean) = updateDemo { f, d ->
        f.doorOpen = open
        d.copy(doorOpen = open)
    }

    override fun demoSetMains(on: Boolean) = updateDemo { f, d ->
        f.onMains = on
        d.copy(onMains = on)
    }

    override fun demoSetBattery(volts: Float) = updateDemo { f, d ->
        f.batteryVolts = volts.toDouble()
        d.copy(batteryVolts = volts)
    }

    override fun demoSetPinLock(locked: Boolean) = updateDemo { f, d ->
        f.pin = if (locked) DEMO_PIN else 0
        d.copy(pinLocked = locked)
    }

    companion object {
        /** Bytes 4–5 of a frame are the raw PIN; hide them wherever a frame starts ("50" + 2 flags). */
        private val PIN_BYTES = Regex("""(50[0-9A-Fa-f]{2})(\\x[0-9A-F]{2}|[^\\])(\\x[0-9A-F]{2}|[^\\])""")

        fun maskPin(text: String): String = PIN_BYTES.replace(text) { "${it.groupValues[1]}••" }

        const val TEMP_DEBOUNCE_MILLIS = 700L
        const val SCAN_MILLIS = 15_000L
        const val BACKGROUND_GRACE_MILLIS = 120_000L
        const val DEMO_PIN = 1234
    }
}
