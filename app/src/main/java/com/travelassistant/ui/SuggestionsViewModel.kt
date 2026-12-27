package com.travelassistant.ui

import com.travelassistant.core.Reach
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.travelassistant.core.Extras
import com.travelassistant.core.Origin
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.PreferencesRepository
import com.travelassistant.core.SuggestionRepository
import com.travelassistant.core.SuggestionResult
import com.travelassistant.core.Vehicle
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SuggestionsUiState(
    val loading: Boolean = false,
    /** Null until a search succeeds. */
    val result: SuggestionResult? = null,
    val error: String? = null,
    /** Where the last search started, and how that point was found. */
    val origin: Origin? = null,
    /** When the last search started. */
    val startedAtMs: Long = 0,
    val vehicle: Vehicle = Vehicle.SCOOTY,
)

class SuggestionsViewModel(
    private val preferencesRepository: PreferencesRepository,
    private val suggestionRepository: SuggestionRepository,
    private val resolver: OriginResolver,
    private val plan: PlanHolder,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(SuggestionsUiState())
    val state: StateFlow<SuggestionsUiState> = _state.asStateFlow()

    val extras: StateFlow<Extras> = plan.extras

    /** Old results are cleared, since they were for other kinds of place. */
    fun chooseExtras(extras: Extras) {
        if (_state.value.loading) return
        plan.extras.value = extras
    }

    init {
        viewModelScope.launch {
            plan.extras.drop(1).collect { _state.update { it.copy(result = null, error = null) } }
        }
        viewModelScope.launch {
            preferencesRepository.preferences.collect { prefs -> _state.update { it.copy(vehicle = prefs.vehicle) } }
        }
    }

    /** Saved with the preferences. The old results are cleared, since they were for the other vehicle. */
    fun chooseVehicle(vehicle: Vehicle) {
        if (_state.value.loading || vehicle == _state.value.vehicle) return
        _state.update { it.copy(vehicle = vehicle, result = null, error = null) }
        viewModelScope.launch {
            runCatching {
                preferencesRepository.save(preferencesRepository.preferences.first().copy(vehicle = vehicle))
            }
        }
    }

    private var reach = Reach()

    /** Old results are cleared when how far or how long changes. */
    fun chooseReach(next: Reach) {
        if (next == reach || _state.value.loading) return
        reach = next
        _state.update { it.copy(result = null, error = null) }
    }

    /** Call only from a user tap, after the location questions have been answered. */
    fun suggest(permissionGranted: Boolean, locationOn: Boolean) {
        if (_state.value.loading) return
        val vehicle = _state.value.vehicle
        _state.value = SuggestionsUiState(loading = true, vehicle = vehicle, startedAtMs = now())
        viewModelScope.launch {
            try {
                val origin = resolver.resolve(plan.from.value, permissionGranted, locationOn)
                _state.update { it.copy(origin = origin) }
                val preferences = resolver.preferences().copy(vehicle = vehicle, extras = plan.extras.value, reach = reach)
                suggestionRepository.suggest(origin.point, preferences)
                    .onSuccess { result -> _state.update { it.copy(result = result) } }
                    .onFailure { e -> _state.update { it.copy(error = e.message ?: GENERIC_ERROR) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Thrown messages are not guaranteed to be safe to show.
                _state.update { it.copy(error = GENERIC_ERROR) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    private companion object {
        const val GENERIC_ERROR = "Could not get suggestions. Please try again."
    }
}
