package com.rakeshsamant.chatfriends.feature.connections

import com.rakeshsamant.chatfriends.data.repository.ChatRepository
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.repository.ConnectionRepository
import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.SafetyRepository
import com.rakeshsamant.chatfriends.domain.model.Connection
import com.rakeshsamant.chatfriends.domain.model.ConnectionRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ConnectionsUiState(
    val loading: Boolean = true,
    val requests: List<ConnectionRequest> = emptyList(),
    val connections: List<Connection> = emptyList(),
    /** otherUserId -> chatId for existing chats. */
    val chatIdByUser: Map<String, String> = emptyMap(),
    val error: String? = null,
    /** One-shot confirmation shown in a snackbar (e.g. "Report submitted"). */
    val notice: String? = null,
)

@HiltViewModel
class ConnectionsViewModel @Inject constructor(
    private val connectionRepository: ConnectionRepository,
    private val chatRepository: ChatRepository,
    private val safetyRepository: SafetyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ConnectionsUiState())
    val state: StateFlow<ConnectionsUiState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val requests = connectionRepository.incomingRequests()
            val connections = connectionRepository.listConnections()
            val chats = chatRepository.listChats()
            _state.update { s ->
                s.copy(
                    loading = false,
                    requests = (requests as? DataResult.Ok)?.value ?: s.requests,
                    connections = (connections as? DataResult.Ok)?.value ?: s.connections,
                    chatIdByUser = (chats as? DataResult.Ok)?.value
                        ?.associate { it.otherUserId to it.id } ?: s.chatIdByUser,
                    error = listOf(requests, connections).filterIsInstance<DataResult.Err>()
                        .firstOrNull()?.message,
                )
            }
        }
    }

    fun accept(id: String) = act { connectionRepository.accept(id) }

    fun reject(id: String) = act { connectionRepository.reject(id) }

    fun remove(connectionId: String) = act { connectionRepository.remove(connectionId) }

    /** Blocking severs the connection server-side, so a refresh drops the row. */
    fun block(userId: String) = act { safetyRepository.block(userId) }

    fun report(userId: String, reason: String, description: String) {
        viewModelScope.launch {
            val r = safetyRepository.report(
                reportedUserId = userId,
                chatId = null,
                reason = reason,
                description = description.ifBlank { null },
                attachRecentMessages = false,
            )
            _state.update {
                if (r is DataResult.Err) it.copy(error = r.message) else it.copy(notice = UiStrings.get(R.string.report_submitted))
            }
        }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    private fun act(block: suspend () -> DataResult<Unit>) {
        viewModelScope.launch {
            when (val r = block()) {
                is DataResult.Ok -> refresh()
                is DataResult.Err -> _state.update { it.copy(error = r.message) }
            }
        }
    }
}
