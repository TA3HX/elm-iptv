package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.Pin
import io.github.ta3hrj.elm.mobile.enterPin

/** One line of a menu; one that [stays] shows something else instead of closing it. */
class Entry(val label: String, val stays: Boolean = false, val action: () -> Unit)

/** A menu as a dialog: large lines that are easy to touch. */
@Composable
fun MenuDialog(title: String, entries: List<Entry>, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (e in entries) {
                Text(
                    e.label, color = TextPrimary,
                    modifier = Modifier.fillMaxWidth().clickable {
                        e.action()
                        if (!e.stays) onClose()
                    }.padding(vertical = 13.dp),
                )
            }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(tx("Kapat", "Close")) } },
)

/** One of several values; the chosen one is marked. */
@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onClose: () -> Unit, onSelect: (T) -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for ((value, label) in options) Choice(label, value == selected) {
                onClose()
                onSelect(value)
            }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(tx("Kapat", "Close")) } },
)

@Composable
fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, color = TextPrimary)
    }
}

/** Asks for one line of text. */
@Composable
fun TextDialog(title: String, label: String, action: String, initial: String = "", onClose: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Field(text, { text = it }, label, KeyboardType.Text) },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                onClose()
                onDone(text)
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tx("Vazgeç", "Cancel")) } },
    )
}

@Composable
private fun PinField(value: String, label: String, onChange: (String) -> Unit) =
    Field(value, { text -> onChange(text.filter { it in '0'..'9' }.take(Pin.LENGTH)) }, label, KeyboardType.NumberPassword)

/** What waits for the PIN, wherever in the app it was asked. */
@Composable
fun PinRequest(model: AppModel) {
    val then = model.pinRequest ?: return
    var pin by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    fun submit() {
        problem = model.enterPin(pin)
        pin = ""
        if (problem == null) {
            model.pinRequest = null
            then()
        }
    }
    AlertDialog(
        onDismissRequest = { model.pinRequest = null },
        title = { Text(tx("PIN girin", "Enter the PIN")) },
        text = {
            Column {
                PinField(pin, tx("PIN (4 rakam)", "PIN (4 digits)")) {
                    pin = it
                    if (it.length == Pin.LENGTH) submit()
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = pin.length == Pin.LENGTH, onClick = { submit() }) { Text(tx("Tamam", "OK")) } },
        dismissButton = { TextButton(onClick = { model.pinRequest = null }) { Text(tx("Vazgeç", "Cancel")) } },
    )
}

@Composable
fun NewPinDialog(onClose: () -> Unit, onDone: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tx("Yeni PIN", "New PIN")) },
        text = {
            Column {
                PinField(first, tx("PIN (4 rakam)", "PIN (4 digits)")) { first = it }
                PinField(second, tx("Tekrar", "Again")) { second = it }
                if (second.length == Pin.LENGTH && first != second) Text(tx("İki PIN aynı değil.", "The two PINs differ."), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = first.length == Pin.LENGTH && first == second, onClick = {
                onClose()
                onDone(first)
            }) { Text(tx("Kaydet", "Save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tx("Vazgeç", "Cancel")) } },
    )
}

@Composable
fun ConfirmDelete(name: String, note: String, onClose: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(tx("$name silinsin mi?", "Delete $name?")) },
    text = { Text(note) },
    confirmButton = {
        TextButton(onClick = {
            onClose()
            onDelete()
        }) { Text(tx("Sil", "Delete"), color = MaterialTheme.colorScheme.error) }
    },
    dismissButton = { TextButton(onClick = onClose) { Text(tx("Vazgeç", "Cancel")) } },
)
