package com.chillplus.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import com.chillplus.app.link.FridgeLink
import com.chillplus.app.link.LinkState
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.ble.observer.ConnectionObserver

/**
 * Real fridge over Bluetooth LE, using Nordic's Android-BLE-Library for the GATT queue,
 * retries and background reconnects (the official app's weak spot).
 *
 * Enables notifications on 0x1002 and writes 20-byte chunks to 0x1001 without response,
 * at the default MTU — exactly what the official app does.
 */
@SuppressLint("MissingPermission") // the UI only creates this after permissions are granted
class BleFridgeLink(
    context: Context,
    private val device: BluetoothDevice,
    override val name: String,
    private val scope: CoroutineScope,
) : FridgeLink {

    override val address: String = device.address

    private val _state = MutableStateFlow(LinkState.DISCONNECTED)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val notifications: Flow<ByteArray> = _notifications.asSharedFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 32)
    override val events: Flow<String> = _events.asSharedFlow()

    private val _rssi = MutableStateFlow<Int?>(null)
    override val rssi: StateFlow<Int?> = _rssi.asStateFlow()

    /** Set while the user asked to disconnect, so we don't auto-reconnect. */
    @Volatile private var userDisconnect = false
    private var reconnectJob: Job? = null
    private var rssiJob: Job? = null

    private val manager = object : BleManager(context) {
        var writeChar: BluetoothGattCharacteristic? = null
        var notifyChar: BluetoothGattCharacteristic? = null

        override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
            val service = gatt.getService(FridgeGatt.SERVICE)
            writeChar = service?.getCharacteristic(FridgeGatt.WRITE)
            notifyChar = service?.getCharacteristic(FridgeGatt.NOTIFY)
            val ok = writeChar != null && notifyChar != null
            if (!ok) {
                val found = gatt.services.joinToString { it.uuid.toString().substring(4, 8) }
                _events.tryEmit("Fridge service 0x1000 not found. Services on this device: $found")
            }
            return ok
        }

        override fun initialize() {
            setNotificationCallback(notifyChar).with { _, data ->
                data.value?.let { _notifications.tryEmit(it) }
            }
            enableNotifications(notifyChar)
                .done { _events.tryEmit("Notifications on 0x1002 enabled") }
                .fail { _, status -> _events.tryEmit("Couldn't enable notifications (status $status)") }
                .enqueue()
        }

        override fun onServicesInvalidated() {
            writeChar = null
            notifyChar = null
        }

        fun writeChunk(bytes: ByteArray) =
            writeCharacteristic(writeChar, bytes, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)

        suspend fun readSignal(): Int = readRssi().suspend()
    }

    init {
        manager.setConnectionObserver(object : ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) {
                _state.value = LinkState.CONNECTING
            }

            override fun onDeviceConnected(device: BluetoothDevice) {
                _events.tryEmit("Connected, discovering services…")
            }

            override fun onDeviceFailedToConnect(device: BluetoothDevice, reason: Int) {
                // While the reconnect loop runs it owns the state and reports each attempt.
                if (reconnectJob?.isActive == true) return
                _state.value = LinkState.DISCONNECTED
                _events.tryEmit("Couldn't connect: ${reasonText(reason)}")
            }

            override fun onDeviceReady(device: BluetoothDevice) {
                _state.value = LinkState.CONNECTED
                _events.tryEmit("Ready")
                startRssiPolling()
            }

            override fun onDeviceDisconnecting(device: BluetoothDevice) {}

            override fun onDeviceDisconnected(device: BluetoothDevice, reason: Int) {
                rssiJob?.cancel()
                _rssi.value = null
                _events.tryEmit("Disconnected: ${reasonText(reason)}")
                if (userDisconnect) _state.value = LinkState.DISCONNECTED else startReconnectLoop()
            }
        })
    }

    override suspend fun connect() {
        userDisconnect = false
        if (manager.isReady) return
        _state.value = LinkState.CONNECTING
        _events.tryEmit("Connecting to $name ($address)…")
        try {
            manager.connect(device)
                .useAutoConnect(false)
                .retry(3, 300)
                .timeout(15_000)
                .suspend()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _events.tryEmit("Connection failed: ${e.message ?: e::class.simpleName}")
            // Keep trying (e.g. the app was opened before walking up to the fridge).
            if (userDisconnect) _state.value = LinkState.DISCONNECTED else startReconnectLoop()
        }
    }

    /**
     * After an unexpected drop, keep making fresh direct connections (what the vendor SDK
     * does) with back-off, until it works or the user disconnects. Android's background
     * "auto connect" gave up after two tries on a real MT45J.
     */
    private fun startReconnectLoop() {
        if (reconnectJob?.isActive == true) return
        _state.value = LinkState.CONNECTING
        reconnectJob = scope.launch {
            var attempt = 0
            while (isActive && !userDisconnect && !manager.isReady) {
                attempt++
                delay(backoffMillis(attempt))
                if (userDisconnect || manager.isReady) break
                _events.tryEmit("Reconnecting (attempt $attempt)…")
                try {
                    manager.connect(device).useAutoConnect(false).timeout(12_000).suspend()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _events.tryEmit("Attempt $attempt failed: ${e.message ?: e::class.simpleName}")
                }
            }
        }
    }

    private fun backoffMillis(attempt: Int): Long = when (attempt) {
        1 -> 1_000
        2 -> 2_000
        3 -> 4_000
        else -> 10_000
    }

    /** Signal strength every 5 s, for the log (helps tell a weak signal from a fridge fault). */
    private fun startRssiPolling() {
        rssiJob?.cancel()
        rssiJob = scope.launch {
            while (isActive && manager.isReady) {
                try {
                    val value = manager.readSignal()
                    _rssi.value = value
                    Log.d("ChillPlus", "RSSI $value dBm")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // not fatal; try again next round
                }
                delay(5_000)
            }
        }
    }

    override suspend fun disconnect() {
        userDisconnect = true
        reconnectJob?.cancel()
        rssiJob?.cancel()
        try {
            manager.disconnect().suspend()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // already disconnected
        }
        _state.value = LinkState.DISCONNECTED
    }

    override suspend fun write(chunk: ByteArray) {
        manager.writeChunk(chunk).suspend()
    }

    override fun release() {
        userDisconnect = true
        reconnectJob?.cancel()
        rssiJob?.cancel()
        manager.close()
        _state.value = LinkState.DISCONNECTED
    }

    private fun reasonText(reason: Int) = when (reason) {
        ConnectionObserver.REASON_SUCCESS -> "by request"
        ConnectionObserver.REASON_TERMINATE_LOCAL_HOST -> "closed by this phone"
        ConnectionObserver.REASON_TERMINATE_PEER_USER -> "closed by the fridge"
        ConnectionObserver.REASON_LINK_LOSS -> "signal lost"
        ConnectionObserver.REASON_NOT_SUPPORTED -> "not an ENGEL fridge (service 0x1000 missing)"
        ConnectionObserver.REASON_CANCELLED -> "cancelled"
        ConnectionObserver.REASON_TIMEOUT -> "timed out — is the fridge on and close by? Is the ENGEL app connected?"
        else -> "reason $reason"
    }
}
