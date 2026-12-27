package com.travelassistant.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

enum class Appearance(val label: String) { SYSTEM("Same as the phone"), LIGHT("Light"), DARK("Dark") }

@Serializable
data class Contact(val name: String, val phone: String)

/** What the user says about themself. Kept on the phone, never logged and never backed up. */
@Serializable
data class Profile(
    val name: String = "",
    val setupDone: Boolean = false,
    val contacts: List<Contact> = emptyList(),
    val mechanics: List<Contact> = emptyList(),
    /** Used in place of the key built into the app when not blank. */
    val geminiKey: String = "",
    val appearance: Appearance = Appearance.SYSTEM,
) {
    /** Without the key, so that printing a profile can't leak it. */
    override fun toString() = "Profile"
}

interface ProfileStore {
    val profile: StateFlow<Profile>
    fun update(change: (Profile) -> Profile)
}
