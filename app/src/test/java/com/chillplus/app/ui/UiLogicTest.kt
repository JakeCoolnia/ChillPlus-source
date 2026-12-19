package com.chillplus.app.ui

import com.chillplus.app.ble.FoundDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    private val fridge = FoundDevice("A1:B2:C3:D4:E5:F6", "MT45J", -80, emptyList())

    @Test
    fun `scan only redraws for real changes`() {
        val s = ScanState().with(fridge)
        assertTrue(ScanState().isNews(fridge))
        assertFalse(s.isNews(fridge.copy(rssi = -82))) // jitter
        assertTrue(s.isNews(fridge.copy(rssi = -70))) // moved closer
        assertTrue(s.isNews(fridge.copy(address = "11:22:33:44:55:66"))) // new device
        assertFalse(s.isNews(fridge.copy(name = null))) // scan response without name
    }

    @Test
    fun `alternating advertising packets keep name and services`() {
        val withServices = fridge.copy(serviceUuids = listOf("00001000-0000-1000-8000-00805f9b34fb"))
        val s = ScanState().with(withServices).with(fridge.copy(name = null, serviceUuids = emptyList()))
        assertEquals("MT45J", s.devices.single().name)
        assertEquals(1, s.devices.single().serviceUuids.size)
        assertFalse(s.isNews(fridge.copy(name = null)))
    }

    @Test
    fun `fridges sort first, then by signal`() {
        val s = ScanState()
            .with(FoundDevice("AA", "Speaker", -40, emptyList()))
            .with(fridge)
            .with(FoundDevice("BB", "Watch", -60, emptyList()))
        assertEquals(listOf("MT45J", "Speaker", "Watch"), s.devices.map { it.name })
        assertEquals(listOf("MT45J"), s.visible.map { it.name })
    }

    @Test
    fun `shared reports hide the PIN bytes`() {
        assertEquals("503D••FDFFEDFF7E0000", MainViewModel.maskPin("503D\\x04\\xD2FDFFEDFF7E0000"))
        // a frame starting mid-notification
        assertEquals("0064002500\\r\\n503D••FD", MainViewModel.maskPin("0064002500\\r\\n503D\\x04\\xD2FD"))
        // printable PIN bytes are hidden too
        assertEquals("5034••2500", MainViewModel.maskPin("5034AB2500"))
        // chunks without a frame start are left alone
        assertEquals("00EEFF000003002A0071", MainViewModel.maskPin("00EEFF000003002A0071"))
    }

    @Test
    fun `install permission hint matches the Android version`() {
        org.junit.Assert.assertTrue(installPermissionHint(37).contains("Always allow"))
        org.junit.Assert.assertTrue(installPermissionHint(37).contains("Ask every time"))
        org.junit.Assert.assertTrue(installPermissionHint(36).contains("Allow from this source"))
        org.junit.Assert.assertFalse(installPermissionHint(36).contains("Always allow"))
    }
}
