package com.chillplus.app.link

import com.chillplus.app.protocol.BatteryProtection
import com.chillplus.app.protocol.FridgeCommand.SetBatteryProtection
import com.chillplus.app.protocol.FridgeCommand.SetPower
import com.chillplus.app.protocol.FridgeCommand.SetTemperature
import com.chillplus.app.protocol.FridgeCommand.SetUnit
import com.chillplus.app.protocol.TempUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class FridgeSessionTest {

    private class Rig(scope: CoroutineScope) {
        val fridge = FakeFridge(Random(1))
        val link = FakeFridgeLink(scope, fridge)
        val session = FridgeSession(link, scope, clock = { 0L })
    }

    private fun TestScope.connected(): Rig {
        val rig = Rig(backgroundScope)
        backgroundScope.launch { rig.session.connect() }
        advanceTimeBy(1_000)
        runCurrent()
        return rig
    }

    @Test
    fun `receives status after connecting`() = runTest {
        val rig = connected()
        assertEquals(LinkState.CONNECTED, rig.session.state.value)
        val s = rig.session.status.value!!
        assertTrue(s.powerOn)
        assertEquals(TempUnit.CELSIUS, s.unit)
        assertEquals(3, s.setTempC)
        assertTrue(rig.session.log.value.isNotEmpty())
        assertEquals(0, rig.session.droppedFrames.value)
    }

    @Test
    fun `set temperature is written, applied and confirmed`() = runTest {
        val rig = connected()
        backgroundScope.launch { assertTrue(rig.session.send(SetTemperature(-12, TempUnit.CELSIUS))) }
        runCurrent()
        assertEquals(listOf(SetTemperature(-12, TempUnit.CELSIUS)), rig.session.pending.value)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(-12, rig.fridge.setC)
        assertEquals(10, rig.fridge.setF) // fridge derived °F
        assertEquals(-12, rig.session.status.value!!.setTempC)
        assertTrue(rig.session.pending.value.isEmpty())
        assertEquals(1, rig.link.framesReceived)
        // 3 outgoing chunks of 20/20/12 bytes were logged
        assertEquals(3, rig.session.log.value.count { it.outgoing })
    }

    @Test
    fun `two quick changes don't undo each other`() = runTest {
        val rig = connected()
        backgroundScope.launch {
            rig.session.send(SetTemperature(-5, TempUnit.CELSIUS))
            rig.session.send(SetPower(false)) // sent before the fridge confirms the first
        }
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(-5, rig.fridge.setC)
        assertFalse(rig.fridge.powerOn)
        assertTrue(rig.session.pending.value.isEmpty())
    }

    @Test
    fun `unit switch then fahrenheit set-point`() = runTest {
        val rig = connected()
        backgroundScope.launch { rig.session.send(SetUnit(TempUnit.FAHRENHEIT)) }
        advanceTimeBy(500); runCurrent()
        assertEquals(TempUnit.FAHRENHEIT, rig.session.status.value!!.unit)
        backgroundScope.launch { rig.session.send(SetTemperature(23, TempUnit.FAHRENHEIT)) }
        advanceTimeBy(500); runCurrent()
        assertEquals(23, rig.fridge.setF)
        assertEquals(-5, rig.fridge.setC)
    }

    @Test
    fun `a lost command is resent once and then confirmed`() = runTest {
        val rig = connected()
        rig.link.ignoreNextCommands = 1
        backgroundScope.launch { rig.session.send(SetPower(false)) }
        advanceTimeBy(1_000); runCurrent()
        assertTrue(rig.fridge.powerOn) // first write was lost
        assertEquals(1, rig.session.pending.value.size)
        advanceTimeBy(1_500); runCurrent()
        assertFalse(rig.fridge.powerOn) // the resend got through
        assertTrue(rig.session.pending.value.isEmpty())
        assertEquals(6, rig.session.log.value.count { it.outgoing })
        assertTrue(rig.session.log.value.any { it.text == "No confirmation yet, resending (2/3): power off" })
    }

    @Test
    fun `power on that needs three sends still gets through`() = runTest {
        val rig = connected()
        rig.link.ignoreNextCommands = 2 // like the real MT45J at 15:47
        backgroundScope.launch { rig.session.send(SetPower(false)) }
        advanceTimeBy(FridgeSession.CONFIRM_TIMEOUT_MILLIS); runCurrent()
        assertFalse(rig.fridge.powerOn)
        assertTrue(rig.session.pending.value.isEmpty())
        assertEquals(9, rig.session.log.value.count { it.outgoing })
    }

    @Test
    fun `a command the fridge ignores is reported after two resends`() = runTest {
        val rig = connected()
        rig.link.ignoreNextCommands = 5
        val messages = mutableListOf<String>()
        backgroundScope.launch { rig.session.events.collect { messages += it } }
        backgroundScope.launch { rig.session.send(SetPower(false)) }
        advanceTimeBy(FridgeSession.CONFIRM_TIMEOUT_MILLIS + 500); runCurrent()
        assertTrue(rig.fridge.powerOn)
        assertTrue(rig.session.pending.value.isEmpty())
        assertEquals(9, rig.session.log.value.count { it.outgoing }) // original + two resends only
        assertEquals(listOf("The fridge didn't accept \"power off\""), messages)
    }

    @Test
    fun `session reports resting voltage and when the last frame came`() = runTest {
        var now = 0L
        // At temperature with no heat leaking in, so the compressor stays off the whole time.
        val fridge = FakeFridge(Random(1)).apply { cabinetC = -18.5; setC = -18; ambientC = -18.5 }
        val link = FakeFridgeLink(backgroundScope, fridge)
        val session = FridgeSession(link, backgroundScope, clock = { now })
        backgroundScope.launch { session.connect() }
        repeat(15) { advanceTimeBy(1_000); now += 1_000; runCurrent() }
        val last = session.lastFrameMillis.value
        assertNotNull(last)
        assertTrue("last frame should be recent", now - last!! in 0..3_000) // the fake reports every 1–2.5 s
        val resting = session.restingVoltage.value
        assertNotNull(resting)
        assertEquals(12.8, resting!!.volts, 0.11) // the fake battery's resting level, ± noise
    }

    @Test
    fun `battery protection reaches the fridge`() = runTest {
        val rig = connected()
        backgroundScope.launch { rig.session.send(SetBatteryProtection(BatteryProtection.HIGH)) }
        advanceTimeBy(500); runCurrent()
        assertEquals(BatteryProtection.HIGH.code, rig.fridge.batteryProtection)
    }

    @Test
    fun `fridge cools toward the set-point`() = runTest {
        val rig = connected()
        val start = rig.fridge.cabinetC
        advanceTimeBy(30_000); runCurrent()
        assertTrue(rig.fridge.cabinetC < start)
        assertTrue(rig.session.status.value!!.cabinetTempC <= 4)
    }

    @Test
    fun `unconfirmed command times out with a message`() = runTest {
        val silent = object : FridgeLink {
            override val name = "silent"
            override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.CONNECTED)
            override val notifications = kotlinx.coroutines.flow.flow<ByteArray> {
                // one valid status, then silence
                emit(com.chillplus.app.protocol.FrameCodec.encode(FakeFridge(Random(1)).status()))
            }
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun write(chunk: ByteArray) {}
        }
        val session = FridgeSession(silent, backgroundScope, clock = { 0L })
        val messages = mutableListOf<String>()
        backgroundScope.launch { session.events.collect { messages += it } }
        runCurrent()
        assertNotNull(session.status.value)
        backgroundScope.launch { session.send(SetPower(false)) }
        advanceTimeBy(FridgeSession.CONFIRM_TIMEOUT_MILLIS + 500); runCurrent()
        assertTrue(session.pending.value.isEmpty())
        assertEquals(1, messages.size)
    }

    @Test
    fun `a write that throws is reported, not thrown`() = runTest {
        val broken = object : FridgeLink {
            override val name = "broken"
            override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.CONNECTED)
            override val notifications = kotlinx.coroutines.flow.flowOf(
                com.chillplus.app.protocol.FrameCodec.encode(FakeFridge(Random(1)).status()),
            )
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun write(chunk: ByteArray) = throw IllegalStateException("link lost")
        }
        val session = FridgeSession(broken, backgroundScope, clock = { 0L })
        val messages = mutableListOf<String>()
        backgroundScope.launch { session.events.collect { messages += it } }
        runCurrent()
        assertFalse(session.send(SetPower(false)))
        runCurrent()
        assertTrue(session.pending.value.isEmpty())
        assertEquals(1, messages.size)
    }

    @Test
    fun `send before any status fails politely`() = runTest {
        val idle = object : FridgeLink {
            override val name = "idle"
            override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.CONNECTED)
            override val notifications = emptyFlow<ByteArray>()
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun write(chunk: ByteArray) {}
        }
        val session = FridgeSession(idle, backgroundScope, clock = { 0L })
        assertFalse(session.send(SetPower(false)))
        assertNull(session.status.value)
    }
}
