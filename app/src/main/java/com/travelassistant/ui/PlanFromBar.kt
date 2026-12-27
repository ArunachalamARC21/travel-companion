package com.travelassistant.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.core.PlanFrom

/** The "Plan from" chip and its dialog. */
@Composable
fun PlanFromBar(
    viewModel: PlanFromViewModel,
    onChanged: () -> Unit = {},
    /** What is tapped to open the dialog. A chip unless the screen gives its own. */
    trigger: @Composable (label: String, open: () -> Unit) -> Unit = { label, open ->
        AssistChip(onClick = open, label = { Text("Plan from: $label  ▾") })
    },
) {
    val choice by viewModel.choice.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    val label = when (val from = choice) {
        PlanFrom.MyLocation -> "My location"
        is PlanFrom.Town -> from.name
    }
    trigger(label) { open = true }

    if (!open) return
    val search by viewModel.search.collectAsStateWithLifecycle()
    fun choose(from: PlanFrom) {
        viewModel.choose(from)
        open = false
        onChanged()
    }
    AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        title = { Text("Plan from") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ListItem(
                    headlineContent = { Text("My location") },
                    modifier = Modifier.clickable { choose(PlanFrom.MyLocation) },
                )
                OutlinedTextField(
                    value = search.query,
                    onValueChange = viewModel::type,
                    label = { Text("City or town in India") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = viewModel::submit, enabled = !search.searching && search.query.isNotBlank()) {
                    Text("Search")
                }
                if (search.searching) CircularProgressIndicator()
                search.message?.let { Text(it) }
                search.results.forEach { town ->
                    ListItem(
                        headlineContent = { Text(town.name) },
                        supportingContent = { Text(town.detail) },
                        modifier = Modifier.clickable { choose(town) },
                    )
                }
                OsmCredit()
            }
        },
    )
}
