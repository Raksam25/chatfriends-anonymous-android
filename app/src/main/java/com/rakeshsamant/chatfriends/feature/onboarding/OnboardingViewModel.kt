package com.rakeshsamant.chatfriends.feature.onboarding

import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.ProfileRepository
import com.rakeshsamant.chatfriends.domain.model.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

val SampleInterests = listOf(
    "Hiking", "Coffee", "Photography", "Live music", "Street food", "Museums", "Yoga",
    "Cycling", "Board games", "Movies", "Beaches", "Nightlife", "Books", "Running", "Languages",
)

data class OnboardingUiState(
    val displayName: String = "",
    val interests: Set<String> = emptySet(),
    val intents: Set<Intent> = emptySet(),
    val photoBytes: ByteArray? = null,
    val locationRationaleSeen: Boolean = false,
    val consent: Boolean = false,
    val verificationRequested: Boolean = false,
    val verificationUrl: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val completed: Boolean = false,
) {
    val canComplete: Boolean get() = displayName.isNotBlank() && consent && !loading
}

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    fun onDisplayNameChange(value: String) = _state.update { it.copy(displayName = value, error = null) }

    fun toggleInterest(interest: String) = _state.update {
        it.copy(interests = if (interest in it.interests) it.interests - interest else it.interests + interest)
    }

    fun toggleIntent(intent: Intent) {
        val selected = intent in _state.value.intents
        _state.update { it.copy(intents = if (selected) it.intents - intent else it.intents + intent) }
        if (intent == Intent.DATING && !selected && !_state.value.verificationRequested) {
            viewModelScope.launch {
                when (val r = profileRepository.startAgeVerification()) {
                    is DataResult.Ok -> _state.update { it.copy(verificationRequested = true, verificationUrl = r.value.url) }
                    is DataResult.Err -> _state.update { it.copy(error = r.message) }
                }
            }
        }
    }

    fun setPhoto(bytes: ByteArray?) = _state.update { it.copy(photoBytes = bytes) }

    fun onLocationRationaleAcknowledged() = _state.update { it.copy(locationRationaleSeen = true) }

    fun onConsentChange(value: Boolean) = _state.update { it.copy(consent = value) }

    fun complete() {
        val s = _state.value
        if (!s.canComplete) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val result = profileRepository.completeOnboarding(
                displayName = s.displayName.trim(),
                interests = s.interests.toList(),
                intents = s.intents.toList(),
                photoBytes = s.photoBytes,
            )
            when (result) {
                is DataResult.Ok -> _state.update { it.copy(loading = false, completed = true) }
                is DataResult.Err -> _state.update { it.copy(loading = false, error = result.message) }
            }
        }
    }
}
