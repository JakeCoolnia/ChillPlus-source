package com.chillplus.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private val DigitsOnly = InputTransformation {
    if (!asCharSequence().all(Char::isDigit)) revertAllChanges()
}

/** Asked for when the fridge reports a PIN, before any controls are shown. */
@Composable
fun PinDialog(onSubmit: (String) -> Boolean, onCancel: () -> Unit) {
    val pin = rememberTextFieldState()
    var wrong by remember { mutableStateOf(false) }
    LaunchedEffect(pin.text) { wrong = false }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Fridge is locked") },
        text = {
            Column {
                Text("Enter the PIN set on the fridge.")
                Spacer(Modifier.height(12.dp))
                OutlinedSecureTextField(
                    state = pin,
                    label = { Text("PIN") },
                    isError = wrong,
                    supportingText = if (wrong) ({ Text("That PIN doesn't match") }) else null,
                    inputTransformation = DigitsOnly.then(InputTransformation.maxLengthReject(6)),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (!onSubmit(pin.text.toString())) wrong = true }, enabled = pin.text.isNotEmpty()) {
                Text("Unlock")
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Disconnect") } },
    )
}
