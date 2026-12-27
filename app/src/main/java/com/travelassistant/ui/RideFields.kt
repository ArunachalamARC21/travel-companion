package com.travelassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** 12.0 as "12", 12.5 as "12.5", nothing as "". */
internal fun plainNumber(value: Double?): String =
    value?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()

/** A figure the user types. Anything that isn't a positive number counts as not entered. */
@Composable
internal fun NumberField(label: String, value: Double?, onChange: (Double?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(plainNumber(value)) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onChange(it.trim().toDoubleOrNull()?.takeIf { number -> number > 0 && number.isFinite() })
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PeopleStepper(people: Int, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("People", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(onClick = { onChange(people - 1) }, enabled = people > 1) { Text("−") }
        Text("$people")
        OutlinedButton(onClick = { onChange(people + 1) }, enabled = people < 8) { Text("+") }
    }
}
