package com.travelassistant.data

import com.travelassistant.core.Profile
import com.travelassistant.core.ProfileStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }

/** [existing] is true when the app was already in use, so an update never asks for setup again. */
class FileProfileStore(private val file: File, existing: Boolean) : ProfileStore {
    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(Profile.serializer(), file.readText()) }
            .getOrElse { Profile(setupDone = existing) },
    )
    override val profile: StateFlow<Profile> = state

    init {
        // Written at once, so a first launch is still known as one after the next update.
        if (!file.exists()) save()
    }

    @Synchronized
    override fun update(change: (Profile) -> Profile) {
        state.value = change(state.value)
        save()
    }

    private fun save() {
        try {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(Profile.serializer(), state.value))
        } catch (e: IOException) {
            return
        }
    }
}
