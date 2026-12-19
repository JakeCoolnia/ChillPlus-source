package com.chillplus.app.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class BluetoothGateTest {

    /** Mimics Android: a request while one is showing is answered at once with an empty result. */
    private class FakeAndroid(val gate: BluetoothGate) {
        var granted = false
        var dialogOpen = false
        var requests = 0
        var denials = 0

        init {
            gate.step = {
                if (granted) gate.finish() else request()
            }
        }

        fun request() {
            requests++
            if (requests > 50) throw AssertionError("asked for permission in a loop")
            if (dialogOpen) {
                gate.onPermissionResult(emptyMap()) { denials++ }
            } else {
                dialogOpen = true
            }
        }

        fun answer(allow: Boolean) {
            dialogOpen = false
            if (allow) granted = true
            gate.onPermissionResult(mapOf("BLUETOOTH_SCAN" to allow, "BLUETOOTH_CONNECT" to allow)) { denials++ }
        }
    }

    @Test
    fun `double tap while asking doesn't loop and runs the action once allowed`() {
        val gate = BluetoothGate()
        val android = FakeAndroid(gate)
        var runs = 0
        gate.whenReady { runs++ }
        gate.whenReady { runs++ } // second tap while the dialog is up
        gate.whenReady { runs++ }
        assertEquals(1, android.requests)
        android.answer(allow = true)
        assertEquals(1, runs)
    }

    @Test
    fun `an empty result is not taken as permission`() {
        val gate = BluetoothGate()
        val android = FakeAndroid(gate)
        var runs = 0
        android.dialogOpen = true // something else is already asking
        gate.whenReady { runs++ }
        assertEquals(0, runs)
        assertEquals(0, android.denials) // quietly dropped, no "needs permission" message
        // The gate isn't stuck: the next tap asks properly.
        android.dialogOpen = false
        gate.whenReady { runs++ }
        android.answer(allow = true)
        assertEquals(1, runs)
    }

    @Test
    fun `denied reports once and the next tap asks again`() {
        val gate = BluetoothGate()
        val android = FakeAndroid(gate)
        var runs = 0
        gate.whenReady { runs++ }
        android.answer(allow = false)
        assertEquals(1, android.denials)
        assertEquals(0, runs)
        gate.whenReady { runs++ }
        assertEquals(2, android.requests)
        android.answer(allow = true)
        assertEquals(1, runs)
    }

    @Test
    fun `already allowed runs straight away every time`() {
        val gate = BluetoothGate()
        val android = FakeAndroid(gate)
        android.granted = true
        var runs = 0
        repeat(5) { gate.whenReady { runs++ } }
        assertEquals(5, runs)
        assertEquals(0, android.requests)
    }
}
