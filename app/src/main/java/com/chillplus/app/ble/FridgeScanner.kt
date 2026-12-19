package com.chillplus.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID

/** GATT layout of the fridge's BLE module (from the decompiled official app). */
object FridgeGatt {
    val SERVICE: UUID = UUID.fromString("00001000-0000-1000-8000-00805f9b34fb")
    val WRITE: UUID = UUID.fromString("00001001-0000-1000-8000-00805f9b34fb")
    val NOTIFY: UUID = UUID.fromString("00001002-0000-1000-8000-00805f9b34fb")

    /**
     * The official app only lists names containing "MT45F", but a real fridge advertised
     * as "MT45J", so match ENGEL's model style (MT + two digits: MT27, MT35, MT45, MT60…).
     */
    private val MODEL_NAME = Regex("MT\\d{2}", RegexOption.IGNORE_CASE)

    fun looksLikeFridgeName(name: String?): Boolean = name != null && MODEL_NAME.containsMatchIn(name)
}

data class FoundDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    val serviceUuids: List<String>,
) {
    val looksLikeFridge: Boolean
        get() = FridgeGatt.looksLikeFridgeName(name) ||
            serviceUuids.any { it.equals(FridgeGatt.SERVICE.toString(), ignoreCase = true) }
}

object BlePermissions {
    /** Runtime permissions needed to scan and connect on this Android version. */
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun granted(context: Context): Boolean = required().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Android 11 and older return no scan results while Location is switched off. */
    fun locationNeededButOff(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) !lm.isLocationEnabled
        else !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) && !lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }
}

/** Finds nearby BLE devices. Unfiltered on purpose so a fridge with an unexpected name still shows. */
@SuppressLint("MissingPermission") // callers check BlePermissions first
class FridgeScanner(context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    val isAvailable: Boolean get() = adapter != null
    val isEnabled: Boolean get() = adapter?.isEnabled == true

    fun remoteDevice(address: String): BluetoothDevice? =
        runCatching { adapter?.getRemoteDevice(address) }.getOrNull()

    fun scan(): Flow<FoundDevice> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("Bluetooth is off"))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toFound())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { trySend(it.toFound()) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException(scanError(errorCode)))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        awaitClose {
            try {
                scanner.stopScan(callback)
            } catch (_: Exception) {
                // Bluetooth was switched off mid-scan; nothing to stop.
            }
        }
    }

    private fun ScanResult.toFound() = FoundDevice(
        address = device.address,
        name = scanRecord?.deviceName ?: runCatching { device.name }.getOrNull(),
        rssi = rssi,
        serviceUuids = scanRecord?.serviceUuids?.map { it.uuid.toString() }.orEmpty(),
    )

    private fun scanError(code: Int) = when (code) {
        ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED ->
            "Android refused to start a scan. Wait 30 seconds and try again."
        ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "This phone doesn't support Bluetooth LE scanning."
        else -> "Bluetooth scan failed (error $code)"
    }
}
