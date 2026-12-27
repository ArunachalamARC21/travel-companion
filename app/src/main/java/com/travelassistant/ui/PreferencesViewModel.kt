package com.travelassistant.ui

import com.travelassistant.core.GeoPoint

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.travelassistant.core.Preferences
import com.travelassistant.core.PreferencesRepository
import com.travelassistant.core.Vehicle
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** What is on screen. Lists are edited as comma-separated text. */
data class PreferencesForm(
    val vehicle: Vehicle = Vehicle.SCOOTY,
    val likes: String = "",
    val avoid: String = "",
    val usualSpots: String = "",
    val listening: String = "",
    val homeBase: String = "",
)

class PreferencesViewModel(
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    // Compose state rather than a Flow, so text field cursors stay in step while typing.
    var form by mutableStateOf(PreferencesForm())
        private set
    var loaded by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    private var stored: Preferences? = null
    private var edited = false

    init {
        viewModelScope.launch {
            preferencesRepository.preferences
                .catch { message = "Could not load preferences." }
                .collect {
                    // The vehicle can also be changed on the Places screen, so an unsaved form follows it.
                    if (edited && stored?.vehicle != it.vehicle) form = form.copy(vehicle = it.vehicle)
                    stored = it
                    if (!edited) show(it)
                }
        }
    }

    fun edit(newForm: PreferencesForm) {
        form = newForm
        edited = true
        message = null
    }

    /** Saved at once. Other fields being edited are left as they are. */
    fun setHome(name: String, point: GeoPoint) {
        val base = stored ?: return
        val next = base.copy(homeBase = name, homeLocation = point)
        form = form.copy(homeBase = name)
        stored = next
        viewModelScope.launch { runCatching { preferencesRepository.save(next) } }
    }

    /** Drops unsaved edits. */
    fun discard() {
        edited = false
        message = null
        stored?.let(::show)
    }

    fun save() {
        val base = stored ?: return
        if (saving) return
        saving = true
        message = null
        val submitted = form
        viewModelScope.launch {
            try {
                val preferences = base.copy(
                    vehicle = submitted.vehicle,
                    likes = submitted.likes.toItems(),
                    avoid = submitted.avoid.toItems(),
                    usualSpots = submitted.usualSpots.toItems(),
                    listening = submitted.listening.toItems(),
                )
                preferencesRepository.save(preferences)
                stored = preferences
                // Keep anything typed while the save was running.
                if (form == submitted) {
                    edited = false
                    show(preferences)
                }
                message = "Saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Could not save preferences."
            } finally {
                saving = false
            }
        }
    }

    private fun show(p: Preferences) {
        form = PreferencesForm(
            vehicle = p.vehicle,
            likes = p.likes.joinToString(", "),
            avoid = p.avoid.joinToString(", "),
            usualSpots = p.usualSpots.joinToString(", "),
            listening = p.listening.joinToString(", "),
            homeBase = p.homeBase,
        )
        loaded = true
    }

    private fun String.toItems(): List<String> =
        split(',').map { it.trim() }.filter { it.isNotEmpty() }
}
