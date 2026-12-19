package com.chillplus.app.ble

/**
 * Tiny state machine for "permission → Bluetooth on → action".
 *
 * Only one request is on screen at a time: tapping again while Android is asking just swaps
 * the action to run. (Android answers a second, overlapping permission request at once with an
 * empty result; treating that as "granted" used to ask again in a loop until the app crashed.)
 */
class BluetoothGate {
    private var pending: (() -> Unit)? = null
    private var asking = false
    var step: () -> Unit = {}

    fun whenReady(action: () -> Unit) {
        pending = action
        if (asking) return
        asking = true
        step()
    }

    fun next() = step()

    /** Result of the permission request; empty means Android dropped it (no answer). */
    fun onPermissionResult(result: Map<String, Boolean>, denied: () -> Unit) {
        when {
            result.isEmpty() -> fail {}
            result.values.all { it } -> next()
            else -> fail(denied)
        }
    }

    fun finish() {
        val action = pending
        pending = null
        asking = false
        action?.invoke()
    }

    fun fail(report: () -> Unit) {
        pending = null
        asking = false
        report()
    }
}
