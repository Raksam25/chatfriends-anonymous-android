package com.rakeshsamant.chatfriends.feature.discover

import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.DiscoveryRepository
import com.rakeshsamant.chatfriends.data.repository.ProfileRepository
import com.rakeshsamant.chatfriends.domain.model.DiscoveryCard
import com.rakeshsamant.chatfriends.domain.model.DiscoveryPreferences
import com.rakeshsamant.chatfriends.domain.model.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val RadiusOptionsMeters = listOf(500, 1_000, 3_000, 5_000, 10_000, 25_000)

enum class DiscoverViewMode { LIST, MAP }

/** Client-side filters layered over server-side preferences (interests are matched on shared interests). */
data class DiscoverFilters(
    val interests: List<String> = emptyList(),
    val language: String = "",
    val intents: Set<Intent> = emptySet(),
    val ageMin: Int = 18,
    val ageMax: Int = 99,
)

data class DiscoverUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val cards: List<DiscoveryCard> = emptyList(),
    val viewMode: DiscoverViewMode = DiscoverViewMode.LIST,
    val prefs: DiscoveryPreferences = DiscoveryPreferences(),
    val filters: DiscoverFilters = DiscoverFilters(),
    val showFilterSheet: Boolean = false,
    val destinationQuery: String = "",
    val activeDestination: String? = null,
    val location: LatLon? = null,
    val locationDenied: Boolean = false,
    val startingConversationWith: String? = null,
    val sharingTravelPlan: Boolean = false,
    val travelPlanShared: Boolean = false,
) {
    val radiusMeters: Int get() = prefs.radiusMeters

    val visibleCards: List<DiscoveryCard>
        get() = cards.filter { card ->
            (filters.intents.isEmpty() || card.intents.any { it in filters.intents }) &&
                (filters.interests.isEmpty() ||
                    card.sharedInterests.any { si -> filters.interests.any { it.equals(si, ignoreCase = true) } })
        }
}

@HiltViewModel
class DiscoverViewModel @Inject constructor(
    private val discovery: DiscoveryRepository,
    private val profiles: ProfileRepository,
    private val locationProvider: LocationProvider,
) : ViewModel() {

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state.asStateFlow()

    private val _openChat = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val openChat: SharedFlow<String> = _openChat.asSharedFlow()

    private var loadJob: Job? = null
    private var prefsLoaded = false

    /** Called once permission is granted (or on first composition if already granted). */
    fun onLocationPermissionGranted() {
        _state.update { it.copy(locationDenied = false) }
        refresh(withLocation = true)
    }

    fun onLocationPermissionDenied() {
        _state.update { it.copy(locationDenied = true, loading = false) }
    }

    fun refresh(withLocation: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            if (!prefsLoaded) {
                (profiles.getPreferences() as? DataResult.Ok)?.let { res ->
                    prefsLoaded = true
                    _state.update { it.copy(prefs = res.value) }
                }
            }
            if (withLocation || _state.value.location == null) {
                locationProvider.lastKnown()?.let { loc ->
                    _state.update { it.copy(location = loc) }
                    discovery.updatePresence(loc.lat, loc.lon)
                }
            }
            val destination = _state.value.activeDestination
            val result = if (destination != null) {
                discovery.byDestination(destination)
            } else {
                discovery.nearby(_state.value.prefs)
            }
            when (result) {
                is DataResult.Ok -> _state.update { it.copy(loading = false, cards = result.value) }
                is DataResult.Err -> _state.update { it.copy(loading = false, error = result.message) }
            }
        }
    }

    fun setViewMode(mode: DiscoverViewMode) = _state.update { it.copy(viewMode = mode) }

    fun setRadius(meters: Int) {
        _state.update { it.copy(prefs = it.prefs.copy(radiusMeters = meters), activeDestination = null, destinationQuery = "") }
        persistPrefs()
        refresh()
    }

    fun onDestinationQueryChange(q: String) = _state.update { it.copy(destinationQuery = q) }

    fun searchDestination() {
        val q = _state.value.destinationQuery.trim()
        _state.update { it.copy(activeDestination = q.ifEmpty { null }, travelPlanShared = false) }
        refresh()
    }

    fun clearDestination() {
        _state.update { it.copy(destinationQuery = "", activeDestination = null, travelPlanShared = false) }
        refresh()
    }

    /**
     * Publishes a 14-day travel plan for the currently searched destination, so other people
     * searching that same destination can find this user via destination_users. Without this,
     * nobody's destination search ever returns results: travel_plans is otherwise never written.
     */
    fun shareTravelPlanForActiveDestination() {
        val destination = _state.value.activeDestination ?: return
        if (_state.value.sharingTravelPlan) return
        _state.update { it.copy(sharingTravelPlan = true, error = null) }
        viewModelScope.launch {
            val today = java.time.LocalDate.now()
            val result = discovery.shareTravelPlan(
                destinationName = destination,
                startDate = today.toString(),
                endDate = today.plusDays(14).toString(),
            )
            _state.update {
                when (result) {
                    is DataResult.Ok -> it.copy(sharingTravelPlan = false, travelPlanShared = true)
                    is DataResult.Err -> it.copy(sharingTravelPlan = false, error = result.message)
                }
            }
        }
    }

    fun openFilters() = _state.update { it.copy(showFilterSheet = true) }
    fun closeFilters() = _state.update { it.copy(showFilterSheet = false) }

    /** Applies the sheet's filters; language/age/intent also go into preferences for server matching. */
    fun applyFilters(filters: DiscoverFilters) {
        _state.update {
            it.copy(
                filters = filters,
                showFilterSheet = false,
                prefs = it.prefs.copy(
                    preferredLanguages = filters.language.split(",").map(String::trim).filter(String::isNotEmpty),
                    ageMin = filters.ageMin,
                    ageMax = filters.ageMax,
                    activeIntents = filters.intents.toList().ifEmpty { it.prefs.activeIntents },
                ),
            )
        }
        persistPrefs()
        refresh()
    }

    fun startConversation(userId: String) {
        if (_state.value.startingConversationWith != null) return
        viewModelScope.launch {
            _state.update { it.copy(startingConversationWith = userId, error = null) }
            when (val res = discovery.startConversation(userId)) {
                is DataResult.Ok -> {
                    _state.update { it.copy(startingConversationWith = null) }
                    _openChat.emit(res.value)
                }
                is DataResult.Err -> _state.update { it.copy(startingConversationWith = null, error = res.message) }
            }
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun persistPrefs() {
        val prefs = _state.value.prefs
        viewModelScope.launch { profiles.updatePreferences(prefs) }
    }
}
