package com.travelassistant.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.travelassistant.data.readBackup
import com.travelassistant.data.writeBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.databases() = getDatabasePath("preferences.db").parentFile!!

/** Starts the app again, so everything is read from the restored files. */
private fun Context.restart() {
    val start = packageManager.getLaunchIntentForPackage(packageName)!!
    startActivity(start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    Runtime.getRuntime().exit(0)
}

/** Moving to another phone: one file out, one file in. */
@Composable
internal fun DataPage() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Uri?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            val done = withContext(Dispatchers.IO) {
                runCatching { writeBackup(context.contentResolver.openOutputStream(uri)!!, context.filesDir, context.databases()) }
            }
            message = if (done.isSuccess) "Saved." else "Couldn't save the file."
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosen = it }

    Text(
        "Your trips, places and settings in one file. Saved conversations, offline maps, the Spotify " +
            "sign-in and your Gemini key are not included. The file holds contact numbers, so keep it private.",
    )
    Button(onClick = { save.launch("travel-assistant-backup.zip") }) { Text("Export") }
    OutlinedButton(onClick = { open.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Import") }
    if (message.isNotEmpty()) Text(message)

    chosen?.let { uri ->
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text("Replace your data?") },
            text = { Text("What is on this phone now is replaced by the file, and the app restarts.") },
            confirmButton = {
                TextButton(onClick = {
                    chosen = null
                    scope.launch {
                        val done = withContext(Dispatchers.IO) {
                            runCatching { readBackup(context.contentResolver.openInputStream(uri)!!, context.filesDir, context.databases()) }
                        }
                        if (done.isSuccess) context.restart() else message = "That file couldn't be read. Nothing was changed."
                    }
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("Cancel") } },
        )
    }
}
