package com.travelassistant.data

import com.travelassistant.core.RideSettings
import com.travelassistant.core.RideStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }

/** One JSON file. A missing or damaged file means nothing has been entered. */
internal class FileRideStore(private val file: File) : RideStore {
    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(RideSettings.serializer(), file.readText()) }.getOrDefault(RideSettings()),
    )
    override val ride: StateFlow<RideSettings> = state

    @Synchronized
    override fun update(change: (RideSettings) -> RideSettings) {
        state.value = change(state.value)
        try {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(RideSettings.serializer(), state.value))
        } catch (e: IOException) {
            return
        }
    }
}
