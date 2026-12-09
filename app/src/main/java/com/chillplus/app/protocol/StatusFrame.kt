package com.chillplus.app.protocol

/**
 * A validated 52-byte frame plus its decoded [status]. Commands are made by copying the
 * last frame the fridge sent and editing a few bytes (see [FridgeCommand]).
 */
class StatusFrame private constructor(private val bytes: ByteArray, val status: FridgeStatus) {

    fun toByteArray(): ByteArray = bytes.copyOf()

    /** A copy of this frame with [command] applied — what gets written back to the fridge. */
    fun with(command: FridgeCommand): StatusFrame {
        val out = bytes.copyOf()
        command.applyTo(out, status)
        val decoded = FrameCodec.decode(out) ?: error("Command $command produced an invalid frame")
        return StatusFrame(out, decoded)
    }

    override fun equals(other: Any?): Boolean = other is StatusFrame && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "StatusFrame(${FrameText.describe(bytes)})"

    companion object {
        fun parse(bytes: ByteArray): StatusFrame? =
            FrameCodec.decode(bytes)?.let { StatusFrame(bytes.copyOf(), it) }

        fun of(status: FridgeStatus): StatusFrame = parse(FrameCodec.encode(status))!!
    }
}

/** Human-readable rendering of raw bytes for logs: printable ASCII as-is, others as `\xHH`. */
object FrameText {
    fun describe(bytes: ByteArray): String = buildString {
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            when {
                c == 0x0D -> append("\\r")
                c == 0x0A -> append("\\n")
                c in 0x20..0x7E -> append(c.toChar())
                else -> append("\\x").append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}
