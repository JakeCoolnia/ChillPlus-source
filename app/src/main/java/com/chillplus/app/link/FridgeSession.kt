package com.chillplus.app.link

import com.chillplus.app.protocol.FrameAssembler
import com.chillplus.app.protocol.FrameText
import com.chillplus.app.protocol.FridgeCommand
import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.StatusFrame
import com.chillplus.app.protocol.writeChunks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One line for the log screen: a received chunk, a sent chunk, or a connection event. */
data class LogEntry(val timeMillis: Long, val kind: Kind, val text: String) {
    enum class Kind { IN, OUT, INFO }

    val outgoing: Boolean get() = kind == Kind.OUT
}

/**
 * Talks to one fridge over a [FridgeLink]: reassembles status frames, sends commands, and
 * tracks which commands the fridge hasn't confirmed yet.
 *
 * Fix over the official app: a command is built on the last status frame **plus every
 * unconfirmed command**, so two quick changes (e.g. temperature then power) don't undo
 * each other.
 */
class FridgeSession(
    val link: FridgeLink,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Mirror of the log for `adb logcat -s ChillPlus` (no-op in unit tests). */
    private val logSink: (String) -> Unit = {},
) {
    private val assembler = FrameAssembler()
    private var lastFrame: StatusFrame? = null
    private val sendLock = Mutex()

    /** Newest request per kind of setting, so a change still waiting its turn can be skipped. */
    private val newestRequest = java.util.concurrent.ConcurrentHashMap<kotlin.reflect.KClass<*>, Long>()
    private val requestCounter = java.util.concurrent.atomic.AtomicLong()

    private val _status = MutableStateFlow<FridgeStatus?>(null)
    val status: StateFlow<FridgeStatus?> = _status.asStateFlow()

    private val _pending = MutableStateFlow<List<FridgeCommand>>(emptyList())
    /** Commands written but not yet reflected in a status frame. */
    val pending: StateFlow<List<FridgeCommand>> = _pending.asStateFlow()

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short messages for the user (snackbar). */
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _framesReceived = MutableStateFlow(0)
    val framesReceived: StateFlow<Int> = _framesReceived.asStateFlow()

    val state: StateFlow<LinkState> get() = link.state

    private val _droppedFrames = MutableStateFlow(0)
    /** Frames started but thrown away (lost chunk or failed checks). */
    val droppedFrames: StateFlow<Int> = _droppedFrames.asStateFlow()

    private val _frameIntervalMillis = MutableStateFlow<Long?>(null)
    /** Average time between status frames (last 10), to learn how often the fridge pushes. */
    val frameIntervalMillis: StateFlow<Long?> = _frameIntervalMillis.asStateFlow()
    private val frameTimes = ArrayDeque<Long>()

    /** The last valid frame exactly as received, for bug reports. */
    val lastFrameBytes: ByteArray? get() = lastFrame?.toByteArray()

    private val _lastFrameMillis = MutableStateFlow<Long?>(null)
    /** When the last valid status frame arrived (clock time), to spot a fridge that went quiet. */
    val lastFrameMillis: StateFlow<Long?> = _lastFrameMillis.asStateFlow()

    private val restingTracker = RestingVoltageTracker()
    private val _restingVoltage = MutableStateFlow<RestingVoltage?>(null)
    /** Battery voltage measured with the compressor off (see [RestingVoltageTracker]). */
    val restingVoltage: StateFlow<RestingVoltage?> = _restingVoltage.asStateFlow()

    private val timeouts = mutableMapOf<FridgeCommand, Job>()

    private val collectors: List<Job> = listOf(
        scope.launch { link.notifications.collect { onNotification(it) } },
        scope.launch { link.events.collect { addLog(LogEntry.Kind.INFO, it) } },
    )

    suspend fun connect() = link.connect()

    suspend fun disconnect() {
        link.disconnect()
        assembler.reset()
    }

    /** Stops listening; call when this session is thrown away. */
    fun close() {
        collectors.forEach { it.cancel() }
        timeouts.values.forEach { it.cancel() }
        timeouts.clear()
    }

    /** Stops listening, disconnects and frees the link. */
    suspend fun shutdown() {
        close()
        try {
            link.disconnect()
        } finally {
            link.release()
        }
    }

    /**
     * Sends [command]. Returns false (and posts an event) if it couldn't be sent.
     * Writes take turns; if a newer change to the same setting arrives while this one is
     * waiting, this one is skipped (returns true): only the latest value is worth sending.
     */
    suspend fun send(command: FridgeCommand): Boolean {
        val ticket = requestCounter.incrementAndGet()
        newestRequest[command::class] = ticket
        return sendLock.withLock { sendNow(command, ticket) }
    }

    private suspend fun sendNow(command: FridgeCommand, ticket: Long): Boolean {
        if (newestRequest[command::class] != ticket) return true // superseded while waiting
        if (link.state.value != LinkState.CONNECTED) {
            _events.tryEmit("Not connected to the fridge")
            return false
        }
        val base = lastFrame ?: run {
            _events.tryEmit("Waiting for the fridge to report in…")
            return false
        }
        // Replace an older unconfirmed command of the same kind (e.g. a previous set-point).
        val (replaced, others) = _pending.value.partition { it::class == command::class }
        replaced.forEach { timeouts.remove(it)?.cancel() }
        val frame = (others + command).fold(base) { f, c -> f.with(c) }

        _pending.value = others + command
        addLog(LogEntry.Kind.INFO, "Sending: ${command.label}")
        try {
            // Never stop half-way through a frame.
            withContext(NonCancellable) { writeFrame(frame) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // e.g. the link dropped mid-write. Report it instead of crashing the caller.
            _pending.update { it - command }
            addLog(LogEntry.Kind.INFO, "Couldn't send ${command.label}: ${e.message ?: e::class.simpleName}")
            _events.tryEmit("Couldn't send \"${command.label}\": the connection dropped")
            return false
        }
        armTimeout(command)
        return true
    }

    /** Writes a frame as 20-byte chunks, avoiding the moment a status frame is arriving. */
    private suspend fun writeFrame(frame: StatusFrame) {
        // The official app waits up to 400 ms rather than write while a frame is arriving.
        var waited = 0
        while (assembler.isAssembling && waited < 400) {
            delay(50)
            waited += 50
        }
        frame.toByteArray().writeChunks().forEachIndexed { i, chunk ->
            if (i > 0) delay(WRITE_GAP_MILLIS)
            link.write(chunk)
            addLog(LogEntry.Kind.OUT, FrameText.describe(chunk))
        }
    }

    /**
     * Writes are "without response", so one can vanish on a weak link (seen on a real MT45J:
     * power-on took three sends). Resend up to [MAX_RESENDS] times, [RESEND_AFTER_MILLIS]
     * apart, then give up after [CONFIRM_TIMEOUT_MILLIS] in total.
     */
    private fun armTimeout(command: FridgeCommand) {
        timeouts.remove(command)?.cancel()
        timeouts[command] = scope.launch {
            for (attempt in 1..MAX_RESENDS) {
                delay(RESEND_AFTER_MILLIS)
                if (command !in _pending.value) break
                if (link.state.value != LinkState.CONNECTED) continue
                sendLock.withLock {
                    val base = lastFrame
                    if (base != null && command in _pending.value) {
                        addLog(LogEntry.Kind.INFO, "No confirmation yet, resending (${attempt + 1}/${MAX_RESENDS + 1}): ${command.label}")
                        try {
                            // Never stop half-way through a frame, even if a confirmation lands.
                            val frame = _pending.value.fold(base) { f, c -> f.with(c) }
                            withContext(NonCancellable) { writeFrame(frame) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            addLog(LogEntry.Kind.INFO, "Resend failed: ${e.message}")
                        }
                    }
                }
            }
            if (command in _pending.value) delay(CONFIRM_TIMEOUT_MILLIS - MAX_RESENDS * RESEND_AFTER_MILLIS)
            if (command in _pending.value) {
                _pending.update { it - command }
                addLog(LogEntry.Kind.INFO, "Not confirmed by the fridge: ${command.label}")
                _events.tryEmit("The fridge didn't accept \"${command.label}\"")
            }
            timeouts.remove(command)
        }
    }

    private fun onNotification(chunk: ByteArray) {
        addLog(LogEntry.Kind.IN, FrameText.describe(chunk))
        val frames = assembler.accept(chunk)
        _droppedFrames.value = assembler.droppedFrames
        frames.forEach(::onFrame)
    }

    private fun onFrame(frame: StatusFrame) {
        lastFrame = frame
        _framesReceived.update { it + 1 }
        val now = clock()
        _lastFrameMillis.value = now
        _restingVoltage.value = restingTracker.update(frame.status, now)
        frameTimes.addLast(now)
        if (frameTimes.size > 11) frameTimes.removeFirst()
        if (frameTimes.size >= 2) {
            _frameIntervalMillis.value = (frameTimes.last() - frameTimes.first()) / (frameTimes.size - 1)
        }
        val confirmed = _pending.value.filter { it.isConfirmedBy(frame.status) }
        if (confirmed.isNotEmpty()) {
            _pending.update { it - confirmed.toSet() }
            confirmed.forEach { timeouts.remove(it)?.cancel() }
        }
        _status.value = frame.status
    }

    private fun addLog(kind: LogEntry.Kind, text: String) {
        val entry = LogEntry(clock(), kind, text)
        _log.update { (it + entry).takeLast(MAX_LOG) }
        logSink("${kind.name.padEnd(4)} $text")
    }

    companion object {
        const val WRITE_GAP_MILLIS = 50L
        const val RESEND_AFTER_MILLIS = 1_200L
        const val MAX_RESENDS = 2
        const val CONFIRM_TIMEOUT_MILLIS = RESEND_AFTER_MILLIS * (MAX_RESENDS + 1)
        const val MAX_LOG = 300
    }
}
