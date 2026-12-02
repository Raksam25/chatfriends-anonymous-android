package com.rakeshsamant.chatfriends.feature.auth

import com.rakeshsamant.chatfriends.data.repository.AuthRepository
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.repository.DataResult
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Period
import javax.inject.Inject

data class AuthUiState(
    val isSignUp: Boolean = false,
    val email: String = "",
    val password: String = "",
    val dateOfBirth: LocalDate? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val ageGateFailed: Boolean = false,
    /** Non-null once auth succeeded; value is needsOnboarding. */
    val authenticated: Boolean? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    fun setSignUp(signUp: Boolean) =
        _state.update { it.copy(isSignUp = signUp, error = null, ageGateFailed = false) }

    fun onEmailChange(value: String) = _state.update { it.copy(email = value, error = null) }

    fun onPasswordChange(value: String) = _state.update { it.copy(password = value, error = null) }

    fun onDateOfBirthChange(value: LocalDate) =
        _state.update { it.copy(dateOfBirth = value, error = null, ageGateFailed = false) }

    fun submit() {
        val s = _state.value
        if (s.loading) return
        if (s.email.isBlank() || s.password.length < 8) {
            _state.update { it.copy(error = UiStrings.get(R.string.err_invalid_credentials_input)) }
            return
        }
        if (s.isSignUp) {
            val dob = s.dateOfBirth
            if (dob == null) {
                _state.update { it.copy(error = UiStrings.get(R.string.err_select_dob)) }
                return
            }
            if (Period.between(dob, LocalDate.now()).years < 18) {
                _state.update { it.copy(ageGateFailed = true, error = null) }
                return
            }
        }
        _state.update { it.copy(loading = true, error = null, ageGateFailed = false) }
        viewModelScope.launch {
            val result = if (s.isSignUp) {
                authRepository.signUpWithEmail(s.email.trim(), s.password, s.dateOfBirth.toString())
            } else {
                authRepository.signInWithEmail(s.email.trim(), s.password)
            }
            when (result) {
                is DataResult.Ok -> {
                    // Sign-up always needs onboarding; sign-in defers to the server-backed check.
                    if (s.isSignUp) {
                        _state.update { it.copy(loading = false, authenticated = true) }
                    } else {
                        when (val done = authRepository.hasCompletedOnboarding()) {
                            is DataResult.Ok ->
                                _state.update { it.copy(loading = false, authenticated = !done.value) }
                            // Could not confirm: stay here and let the user retry rather than guess
                            // (guessing "done" would skip onboarding and its consent step).
                            is DataResult.Err -> _state.update {
                                it.copy(
                                    loading = false,
                                    error = UiStrings.get(R.string.err_signed_in_load_failed),
                                )
                            }
                        }
                    }
                }
                is DataResult.Err -> _state.update { it.copy(loading = false, error = result.message) }
            }
        }
    }

    fun onAuthenticatedHandled() = _state.update { it.copy(authenticated = null) }
}
