package com.rakeshsamant.chatfriends.core.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rakeshsamant.chatfriends.data.repository.AuthRepository
import com.rakeshsamant.chatfriends.data.repository.DataResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** [Error]: signed in, but the server could not be asked whether onboarding is done. Never guess. */
enum class RootState { Loading, LoggedOut, NeedsOnboarding, Ready, Error }

@HiltViewModel
class RootViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RootState.Loading)
    val state: StateFlow<RootState> = _state.asStateFlow()

    init { resolve() }

    fun retry() {
        _state.value = RootState.Loading
        resolve()
    }

    private fun resolve() {
        viewModelScope.launch {
            _state.value = if (!authRepository.isLoggedIn()) {
                RootState.LoggedOut
            } else {
                when (val r = authRepository.hasCompletedOnboarding()) {
                    is DataResult.Ok -> if (r.value) RootState.Ready else RootState.NeedsOnboarding
                    is DataResult.Err -> RootState.Error
                }
            }
        }
    }
}
