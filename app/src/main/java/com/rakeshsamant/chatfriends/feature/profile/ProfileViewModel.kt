package com.rakeshsamant.chatfriends.feature.profile

import com.rakeshsamant.chatfriends.data.repository.AuthRepository
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.ProfileRepository
import com.rakeshsamant.chatfriends.domain.model.DiscoveryPreferences
import com.rakeshsamant.chatfriends.domain.model.Gender
import com.rakeshsamant.chatfriends.domain.model.Intent
import com.rakeshsamant.chatfriends.domain.model.Profile
import com.rakeshsamant.chatfriends.domain.model.ProfileVisibility
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

val RadiusOptionsMeters = listOf(500, 1000, 3000, 5000, 10000, 25000)

val LanguageOptions = listOf("English", "Spanish", "French", "German", "Portuguese", "Hindi", "Arabic", "Chinese", "Japanese")

data class ProfileUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val profile: Profile? = null,
    val prefs: DiscoveryPreferences = DiscoveryPreferences(),
    val dirty: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val showDeleteDialog: Boolean = false,
    val deleting: Boolean = false,
    val signedOut: Boolean = false,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ProfileUiState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val profile = profileRepository.getMyProfile()
            val prefs = profileRepository.getPreferences()
            _state.update { s ->
                s.copy(
                    loading = false,
                    profile = (profile as? DataResult.Ok)?.value ?: s.profile,
                    prefs = (prefs as? DataResult.Ok)?.value ?: s.prefs,
                    dirty = false,
                    error = (profile as? DataResult.Err)?.message ?: (prefs as? DataResult.Err)?.message,
                )
            }
        }
    }

    private fun editProfile(block: (Profile) -> Profile) =
        _state.update { s -> s.profile?.let { s.copy(profile = block(it), dirty = true, message = null) } ?: s }

    private fun editPrefs(block: (DiscoveryPreferences) -> DiscoveryPreferences) =
        _state.update { it.copy(prefs = block(it.prefs), dirty = true, message = null) }

    fun onDisplayNameChange(v: String) = editProfile { it.copy(displayName = v) }
    fun onBioChange(v: String) = editProfile { it.copy(bio = v.ifBlank { null }) }
    fun onCityChange(v: String) = editProfile { it.copy(city = v.ifBlank { null }) }
    fun onVisibilityChange(v: ProfileVisibility) = editProfile { it.copy(visibility = v) }

    fun onRadiusChange(meters: Int) = editPrefs { it.copy(radiusMeters = meters) }

    fun toggleLanguage(language: String) = editPrefs {
        it.copy(
            preferredLanguages = if (language in it.preferredLanguages) it.preferredLanguages - language
            else it.preferredLanguages + language,
        )
    }

    fun onAgeRangeChange(min: Int, max: Int) = editPrefs { it.copy(ageMin = min, ageMax = max) }

    fun toggleGender(gender: Gender) = editPrefs {
        it.copy(
            preferredGenders = if (gender in it.preferredGenders) it.preferredGenders - gender
            else it.preferredGenders + gender,
        )
    }

    fun toggleActiveIntent(intent: Intent) = editPrefs {
        it.copy(
            activeIntents = if (intent in it.activeIntents) it.activeIntents - intent else it.activeIntents + intent,
        )
    }

    fun onOnlineDiscoveryChange(enabled: Boolean) = editPrefs { it.copy(onlineDiscoveryEnabled = enabled) }

    fun save() {
        val s = _state.value
        val profile = s.profile ?: return
        if (s.saving) return
        if (profile.displayName.isBlank()) {
            _state.update { it.copy(error = UiStrings.get(R.string.err_display_name_empty)) }
            return
        }
        _state.update { it.copy(saving = true, error = null, message = null) }
        viewModelScope.launch {
            val p = profileRepository.updateMyProfile(profile)
            val q = profileRepository.updatePreferences(s.prefs)
            val err = (p as? DataResult.Err)?.message ?: (q as? DataResult.Err)?.message
            _state.update {
                it.copy(
                    saving = false,
                    error = err,
                    dirty = err != null,
                    message = if (err == null) UiStrings.get(R.string.saved) else null,
                )
            }
        }
    }

    fun requestDelete() = _state.update { it.copy(showDeleteDialog = true) }

    fun dismissDelete() = _state.update { it.copy(showDeleteDialog = false) }

    fun confirmDelete(password: String) {
        if (_state.value.deleting) return
        _state.update { it.copy(deleting = true, showDeleteDialog = false, error = null) }
        viewModelScope.launch {
            when (val r = profileRepository.deleteAccount(password)) {
                is DataResult.Ok -> {
                    authRepository.signOut()
                    _state.update { it.copy(deleting = false, signedOut = true) }
                }
                is DataResult.Err -> _state.update { it.copy(deleting = false, error = r.message) }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            authRepository.signOut()
            _state.update { it.copy(signedOut = true) }
        }
    }
}
