package com.rakeshsamant.chatfriends.feature.chat

import com.rakeshsamant.chatfriends.data.repository.ChatRepository
import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.domain.model.ChatRoom
import com.rakeshsamant.chatfriends.domain.model.ChatType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChatsUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val permanent: List<ChatRoom> = emptyList(),
    val temporary: List<ChatRoom> = emptyList(),
    val error: String? = null,
) {
    val isEmpty: Boolean get() = permanent.isEmpty() && temporary.isEmpty()
}

@HiltViewModel
class ChatsViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatsUiState())
    val state: StateFlow<ChatsUiState> = _state.asStateFlow()

    init { load(initial = true) }

    fun refresh() = load(initial = false)

    private fun load(initial: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(loading = initial, refreshing = !initial, error = null) }
            when (val r = chatRepository.listChats()) {
                is DataResult.Ok -> {
                    val sorted = r.value.sortedByDescending { it.lastMessageAt.orEmpty() }
                    _state.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            permanent = sorted.filter { c -> c.type == ChatType.PERMANENT },
                            temporary = sorted.filter { c -> c.type == ChatType.TEMPORARY },
                        )
                    }
                }
                is DataResult.Err -> _state.update {
                    it.copy(loading = false, refreshing = false, error = r.message)
                }
            }
        }
    }
}
