package com.chillplus.app.link

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

enum class LinkState { DISCONNECTED, CONNECTING, CONNECTED }

/**
 * Byte-level connection to one fridge: notifications in, writes out.
 * Implemented by the demo fridge ([FakeFridgeLink]) and real Bluetooth ([BleFridgeLink]:
 * service 0x1000, write 0x1001, notify 0x1002).
 */
interface FridgeLink {
    val name: String

    /** Bluetooth address, or null for the demo fridge. */
    val address: String? get() = null

    val state: StateFlow<LinkState>

    /** Raw notification payloads from characteristic 0x1002. */
    val notifications: Flow<ByteArray>

    /** Signal strength in dBm while connected, or null (demo fridge / unknown). */
    val rssi: StateFlow<Int?>? get() = null

    /** Human-readable connection events for the log ("Connected", "Link lost", …). */
    val events: Flow<String> get() = emptyFlow()

    suspend fun connect()
    suspend fun disconnect()

    /** One write-without-response to characteristic 0x1001 (≤ 20 bytes). */
    suspend fun write(chunk: ByteArray)

    /** Frees the connection for good; the link can't be used afterwards. */
    fun release() {}
}
