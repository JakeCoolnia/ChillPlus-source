package com.chillplus.app.protocol

import com.chillplus.app.protocol.FrameCodec.FRAME_LENGTH

/**
 * Turns BLE notifications back into 52-byte status frames.
 *
 * The fridge's BLE module is a serial bridge: it streams bytes and cuts them into
 * 20-byte notifications **without regard to frame boundaries** (seen on a real MT45J:
 * one notification can hold the end of one frame and the start of the next). So this
 * treats the input as a byte stream: find `"50"`, check that byte 50–51 is `\r\n` and the
 * frame validates, emit it; otherwise skip a byte and look again.
 *
 * The official app assumes each frame starts a fresh notification and silently loses
 * every frame that doesn't.
 */
class FrameAssembler {
    private val buffer = ByteArray(BUFFER_SIZE)
    private var length = 0

    /** True while part of a frame has arrived; the app avoids writing during this window. */
    val isAssembling: Boolean get() = length > 0

    /** Candidate frames that were thrown away (corrupt, or a chunk went missing). */
    var droppedFrames: Int = 0
        private set

    /** Feeds one notification; returns every frame it completes (usually 0 or 1). */
    fun accept(chunk: ByteArray): List<StatusFrame> {
        append(chunk)
        val frames = mutableListOf<StatusFrame>()
        while (true) {
            val start = findStart()
            if (start < 0) {
                // Keep a trailing '5' in case the next chunk begins with '0'.
                val keep = if (length > 0 && buffer[length - 1] == FIVE) 1 else 0
                discard(length - keep)
                break
            }
            discard(start)
            if (length < FRAME_LENGTH) break
            val frame = if (buffer[50] == CR && buffer[51] == LF) StatusFrame.parse(buffer.copyOf(FRAME_LENGTH)) else null
            if (frame != null) {
                frames += frame
                discard(FRAME_LENGTH)
            } else {
                droppedFrames++
                discard(1) // false start (or damaged frame): look for the next "50"
            }
        }
        return frames
    }

    fun reset() {
        length = 0
    }

    private fun append(chunk: ByteArray) {
        if (chunk.size >= BUFFER_SIZE) {
            chunk.copyInto(buffer, 0, chunk.size - BUFFER_SIZE, chunk.size)
            length = BUFFER_SIZE
            return
        }
        val overflow = length + chunk.size - BUFFER_SIZE
        if (overflow > 0) discard(overflow)
        chunk.copyInto(buffer, length)
        length += chunk.size
    }

    private fun findStart(): Int {
        for (i in 0 until length - 1) {
            if (buffer[i] == FIVE && buffer[i + 1] == ZERO) return i
        }
        return -1
    }

    private fun discard(count: Int) {
        if (count <= 0) return
        if (count >= length) {
            length = 0
            return
        }
        buffer.copyInto(buffer, 0, count, length)
        length -= count
    }

    private companion object {
        const val BUFFER_SIZE = 4 * FRAME_LENGTH
        const val FIVE = '5'.code.toByte()
        const val ZERO = '0'.code.toByte()
        const val CR: Byte = 0x0D
        const val LF: Byte = 0x0A
    }
}

/** Splits an outgoing frame into BLE-sized writes (the app uses 20 bytes, 50 ms apart). */
fun ByteArray.writeChunks(size: Int = 20): List<ByteArray> =
    (indices step size).map { copyOfRange(it, minOf(it + size, this.size)) }
