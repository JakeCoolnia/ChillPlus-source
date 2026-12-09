package com.chillplus.app.ble

import android.content.Context
import androidx.core.content.edit

data class SavedFridge(val address: String, val name: String)

/** Remembers the last fridge, plus per-fridge choices, so reconnecting is one tap. */
class FridgePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("chillplus", Context.MODE_PRIVATE)

    var saved: SavedFridge?
        get() = prefs.getString(KEY_ADDRESS, null)?.let { SavedFridge(it, prefs.getString(KEY_NAME, null) ?: "Fridge") }
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_ADDRESS)
                remove(KEY_NAME)
            } else {
                putString(KEY_ADDRESS, value.address)
                putString(KEY_NAME, value.name)
            }
        }

    /**
     * The PIN the user unlocked this fridge with. Not a secret worth protecting: the fridge
     * sends it to every phone that connects. Only used to skip the prompt next time.
     */
    fun pinFor(address: String): Int? = prefs.getInt(pinKey(address), -1).takeIf { it >= 0 }

    fun setPin(address: String, pin: Int) = prefs.edit { putInt(pinKey(address), pin) }

    /** Whether the user has allowed changes (left read-only test mode) for this fridge. */
    fun allowChangesFor(address: String): Boolean = prefs.getBoolean(allowKey(address), false)

    fun setAllowChanges(address: String, allowed: Boolean) = prefs.edit { putBoolean(allowKey(address), allowed) }

    private fun pinKey(address: String) = "pin_$address"
    private fun allowKey(address: String) = "allow_changes_$address"

    private companion object {
        const val KEY_ADDRESS = "fridge_address"
        const val KEY_NAME = "fridge_name"
    }
}
