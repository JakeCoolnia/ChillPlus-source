package com.chillplus.app.link

import com.chillplus.app.protocol.FrameCodec
import com.chillplus.app.protocol.writeChunks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A [FridgeLink] backed by [FakeFridge]. It speaks the real wire format — frames are
 * encoded, split into 20-byte notifications, and writes are reassembled and decoded —
 * so demo mode exercises the same code paths as a real fridge.
 */
class FakeFridgeLink(
    private val scope: CoroutineScope,
    val fridge: FakeFridge = FakeFridge(),
    private val tickMillis: Long = 1_000,
    private val connectDelayMillis: Long = 600,
) : FridgeLink {

    override val name = "Demo fridge"

    private val _state = MutableStateFlow(LinkState.DISCONNECTED)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val notifications: Flow<ByteArray> = _notifications.asSharedFlow()

    private var job: Job? = null
    private val writeBuffer = ByteArray(FrameCodec.FRAME_LENGTH)
    private var writeCount = 0

    /** Test hook: silently drop this many incoming command frames (like a lost write). */
    var ignoreNextCommands = 0

    /** How many complete command frames the fake fridge has received. */
    var framesReceived = 0
        private set

    override suspend fun connect() {
        if (_state.value != LinkState.DISCONNECTED) return
        _state.value = LinkState.CONNECTING
        delay(connectDelayMillis)
        _state.value = LinkState.CONNECTED
        job = scope.launch {
            while (isActive) {
                push()
                delay(tickMillis)
                fridge.step(tickMillis / 1000.0)
            }
        }
    }

    override suspend fun disconnect() {
        job?.cancel()
        job = null
        writeCount = 0
        _state.value = LinkState.DISCONNECTED
    }

    override suspend fun write(chunk: ByteArray) {
        check(_state.value == LinkState.CONNECTED) { "not connected" }
        if (chunk.size >= 20 && FrameCodec.isFrameStart(chunk)) writeCount = 0
        if (writeCount + chunk.size > writeBuffer.size) {
            writeCount = 0
            return
        }
        chunk.copyInto(writeBuffer, writeCount)
        writeCount += chunk.size
        if (writeCount == writeBuffer.size) {
            writeCount = 0
            FrameCodec.decode(writeBuffer)?.let {
                if (ignoreNextCommands > 0) {
                    ignoreNextCommands--
                    return
                }
                framesReceived++
                fridge.apply(it)
                scope.launch {
                    delay(RESPONSE_DELAY_MILLIS)
                    push()
                }
            }
        }
    }

    private suspend fun push() {
        if (_state.value != LinkState.CONNECTED) return
        for (c in FrameCodec.encode(fridge.status()).writeChunks()) _notifications.emit(c)
    }

    companion object {
        const val RESPONSE_DELAY_MILLIS = 150L
    }
}
