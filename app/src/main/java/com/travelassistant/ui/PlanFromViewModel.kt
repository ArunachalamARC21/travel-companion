package com.travelassistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.travelassistant.core.Manager
import com.travelassistant.core.PlanFrom
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.TownSearch
import com.travelassistant.core.Workers
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TownSearchState(
    val query: String = "",
    val searching: Boolean = false,
    val results: List<PlanFrom.Town> = emptyList(),
    val message: String? = null,
)

class PlanFromViewModel(
    private val towns: TownSearch,
    private val plan: PlanHolder,
    private val manager: Manager = Manager(),
) : ViewModel() {

    val choice: StateFlow<PlanFrom> = plan.from

    private val _search = MutableStateFlow(TownSearchState())
    val search: StateFlow<TownSearchState> = _search.asStateFlow()

    /** Typing only changes the text. Nothing is sent until [submit]. */
    fun type(query: String) = _search.update { it.copy(query = query) }

    fun submit() {
        val query = _search.value.query.trim()
        if (query.isEmpty() || _search.value.searching) return
        _search.update { it.copy(searching = true, message = null, results = emptyList()) }
        viewModelScope.launch {
            try {
                val found = manager.run(Workers.SEARCH_TOWN) { towns.search(query) }
                _search.update {
                    it.copy(results = found, message = if (found.isEmpty()) "No town in India by that name." else null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _search.update { it.copy(message = "Town search didn't work. Check your connection.") }
            } finally {
                _search.update { it.copy(searching = false) }
            }
        }
    }

    fun choose(from: PlanFrom) {
        plan.from.value = from
        _search.value = TownSearchState()
    }
}
