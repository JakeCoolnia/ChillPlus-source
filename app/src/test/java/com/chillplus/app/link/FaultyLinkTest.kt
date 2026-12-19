package com.chillplus.app.link

import com.chillplus.app.protocol.BatteryProtection
import com.chillplus.app.protocol.FridgeCommand
import com.chillplus.app.protocol.FridgeCommand.SetBrightness
import com.chillplus.app.protocol.FridgeCommand.SetBuzzer
import com.chillplus.app.protocol.FridgeCommand.SetTemperature
import com.chillplus.app.protocol.TempUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/**
 * The live session path against a misbehaving fridge (Chill+'s "fake eero" tests): the demo
 * fridge speaks the real wire format, and [FaultyLink] damages it on the way.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FaultyLinkTest {

    /** Wraps [FakeFridgeLink] and breaks the byte stream and writes on request. */
    private class FaultyLink(scope: CoroutineScope, val inner: FakeFridgeLink, private val rnd: Random) : FridgeLink {
        override val name = "Faulty fridge"
        override val state: StateFlow<LinkState> get() = inner.state

        /** Re-slice the byte stream into random 1–20 byte notifications. */
        var reslice = false
        /** Chance of a burst of random bytes just before a frame starts (between frames). */
        var garbageChance = 0.0
        /** Chance of a burst of random bytes before any other notification (inside a frame). */
        var garbageInsideChance = 0.0
        /** Chance of losing a whole notification. */
        var dropChance = 0.0
        /** Chance of flipping one byte of a notification. */
        var corruptChance = 0.0
        /** Make this many next writes throw, like a link dropping mid-write. */
        var failWrites = 0

        private val out = MutableSharedFlow<ByteArray>(extraBufferCapacity = 4096)
        override val notifications: Flow<ByteArray> = out.asSharedFlow()
        private var pending = ByteArray(0)

        init {
            scope.launch {
                inner.notifications.collect { chunk ->
                    if (rnd.nextDouble() < dropChance) return@collect
                    var c = chunk
                    if (rnd.nextDouble() < corruptChance) c = c.copyOf().also { it[rnd.nextInt(it.size)] = rnd.nextInt(256).toByte() }
                    val startsFrame = c.size >= 2 && c[0] == '5'.code.toByte() && c[1] == '0'.code.toByte()
                    val chance = if (startsFrame) garbageChance else garbageInsideChance
                    if (rnd.nextDouble() < chance) out.emit(ByteArray(rnd.nextInt(1, 30)) { rnd.nextInt(256).toByte() })
                    if (!reslice) {
                        out.emit(c)
                    } else {
                        pending += c
                        while (pending.isNotEmpty()) {
                            val n = rnd.nextInt(1, 21).coerceAtMost(pending.size)
                            out.emit(pending.copyOfRange(0, n))
                            pending = pending.copyOfRange(n, pending.size)
                        }
                    }
                }
            }
        }

        override suspend fun connect() = inner.connect()
        override suspend fun disconnect() = inner.disconnect()
        override suspend fun write(chunk: ByteArray) {
            if (failWrites > 0) {
                failWrites--
                throw IOException("GATT write failed")
            }
            inner.write(chunk)
        }
    }

    private class Rig(scope: CoroutineScope, seed: Int) {
        val fridge = FakeFridge(Random(seed))
        val inner = FakeFridgeLink(scope, fridge)
        val link = FaultyLink(scope, inner, Random(seed))
        val session = FridgeSession(link, scope, clock = { 0L })
        val events = mutableListOf<String>()

        init {
            scope.launch { session.events.collect { events += it } }
        }
    }

    private fun TestScope.rig(seed: Int = 7, setup: FaultyLink.() -> Unit = {}): Rig {
        val r = Rig(backgroundScope, seed)
        r.link.setup()
        backgroundScope.launch { r.session.connect() }
        advanceTimeBy(1_500)
        runCurrent()
        return r
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `random notification sizes still give every frame`() = runTest {
        val r = rig { reslice = true }
        wait(60_000)
        assertTrue("frames: ${r.session.framesReceived.value}", r.session.framesReceived.value >= 55)
        assertEquals(0, r.session.droppedFrames.value)
        assertEquals(r.fridge.status().setTempC, r.session.status.value?.setTempC)
    }

    @Test
    fun `garbage between frames is skipped and readings stay right`() = runTest {
        val r = rig { garbageChance = 0.3 }
        wait(60_000)
        assertTrue("frames: ${r.session.framesReceived.value}", r.session.framesReceived.value >= 55)
        assertEquals(r.fridge.status().setTempC, r.session.status.value?.setTempC)
        assertEquals(r.fridge.status().powerOn, r.session.status.value?.powerOn)
    }

    @Test
    fun `garbage inside frames loses only those frames`() = runTest {
        val r = rig { garbageInsideChance = 0.3 }
        wait(60_000)
        // A frame with junk in the middle is thrown away (about half of them here), never misread.
        assertTrue("frames: ${r.session.framesReceived.value}", r.session.framesReceived.value >= 20)
        assertTrue(r.session.droppedFrames.value > 0)
        assertEquals(r.fridge.status().setTempC, r.session.status.value?.setTempC)
    }

    @Test
    fun `lost and damaged notifications never crash and frames keep coming`() = runTest {
        val r = rig(seed = 3) { reslice = true; dropChance = 0.05; corruptChance = 0.05; garbageChance = 0.1; garbageInsideChance = 0.05 }
        wait(120_000)
        // Some frames are lost, but the stream recovers after each fault.
        assertTrue("frames: ${r.session.framesReceived.value}", r.session.framesReceived.value >= 60)
        assertEquals(LinkState.CONNECTED, r.session.state.value)
    }

    @Test
    fun `commands get through a lossy link thanks to resends`() = runTest {
        val r = rig(seed = 11) { dropChance = 0.1 }
        r.inner.ignoreNextCommands = 1 // the first write vanishes, like on a weak real link
        backgroundScope.launch { r.session.send(SetTemperature(-10, TempUnit.CELSIUS)) }
        wait(6_000)
        assertEquals(-10, r.fridge.setC)
        assertTrue(r.session.pending.value.isEmpty())
    }

    @Test
    fun `a failed write is reported, not thrown, and the next one works`() = runTest {
        val r = rig { failWrites = 1 }
        var first: Boolean? = null
        backgroundScope.launch { first = r.session.send(SetBuzzer(false)) }
        wait(500)
        assertEquals(false, first)
        assertTrue(r.session.pending.value.isEmpty())
        assertTrue(r.events.any { it.startsWith("Couldn't send") })
        var second: Boolean? = null
        backgroundScope.launch { second = r.session.send(SetBuzzer(false)) }
        wait(3_000)
        assertEquals(true, second)
        assertFalse(r.fridge.buzzerOn)
    }

    @Test
    fun `link dropping with a change in flight gives up cleanly`() = runTest {
        val r = rig()
        r.inner.ignoreNextCommands = 5
        backgroundScope.launch { r.session.send(SetBrightness(0)) }
        wait(300)
        backgroundScope.launch { r.inner.disconnect() }
        wait(10_000)
        assertTrue("pending should clear", r.session.pending.value.isEmpty())
        assertTrue(r.events.any { it.contains("didn't accept") })
    }

    @Test
    fun `hundreds of rapid commands end in the last value`() = runTest {
        val r = rig(seed = 5)
        val rnd = Random(5)
        var lastTemp = 3
        var lastBrightness = r.fridge.brightness
        var lastProtection = r.fridge.batteryProtection
        repeat(300) { i ->
            val c: FridgeCommand = when (i % 3) {
                0 -> SetTemperature(rnd.nextInt(-20, 10), TempUnit.CELSIUS).also { lastTemp = it.value }
                1 -> SetBrightness(rnd.nextInt(0, 4)).also { lastBrightness = it.level }
                else -> FridgeCommand.SetBatteryProtection(BatteryProtection.entries[rnd.nextInt(BatteryProtection.entries.size)])
                    .also { lastProtection = it.level.code }
            }
            backgroundScope.launch { r.session.send(c) }
            wait(rnd.nextLong(0, 40))
        }
        wait(10_000)
        assertTrue(r.session.pending.value.isEmpty())
        assertTrue(r.session.log.value.size <= FridgeSession.MAX_LOG)
        // Each kind of setting ends at the last value sent for it, on the fridge and on screen.
        assertEquals(lastTemp, r.fridge.setC)
        assertEquals(lastBrightness, r.fridge.brightness)
        assertEquals(lastProtection, r.fridge.batteryProtection)
        assertEquals(lastTemp, r.session.status.value?.setTempC)
        assertEquals(LinkState.CONNECTED, r.session.state.value)
    }

    @Test
    fun `connect, drop and reconnect many times`() = runTest {
        val r = rig()
        repeat(50) {
            backgroundScope.launch { r.session.disconnect() }
            wait(100)
            backgroundScope.launch { r.session.connect() }
            wait(1_500)
            assertEquals(LinkState.CONNECTED, r.session.state.value)
        }
        val before = r.session.framesReceived.value
        wait(5_000)
        assertTrue(r.session.framesReceived.value > before)
        assertEquals(0, r.session.droppedFrames.value)
    }
}
