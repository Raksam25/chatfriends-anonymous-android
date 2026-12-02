package com.rakeshsamant.chatfriends.feature.chat

import com.rakeshsamant.chatfriends.data.repository.AuthRepository
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.data.repository.ChatRepository
import com.rakeshsamant.chatfriends.data.repository.ConnectionRepository
import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.SafetyRepository
import com.rakeshsamant.chatfriends.domain.model.ChatRoom
import com.rakeshsamant.chatfriends.domain.model.ChatType
import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageType
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChatDetailUiState(
    val loading: Boolean = true,
    val currentUserId: String? = null,
    val chat: ChatRoom? = null,
    val messages: List<Message> = emptyList(),
    val input: String = "",
    val muted: Boolean = false,
    val requestPending: Boolean = false,
    val message: String? = null,
    val closed: Boolean = false,
    /** Storage path -> freshly-signed display URL, resolved on demand (see resolveMedia). */
    val mediaUrls: Map<String, String> = emptyMap(),
) {
    val revealed: Boolean get() = chat?.profileRevealed == true || chat?.type == ChatType.PERMANENT
    val title: String get() = chat?.otherAlias ?: UiStrings.get(R.string.chat_title_fallback)
    val otherUserId: String? get() = chat?.otherUserId
}

@HiltViewModel
class ChatDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val chatRepository: ChatRepository,
    private val connectionRepository: ConnectionRepository,
    private val safetyRepository: SafetyRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val chatId: String = checkNotNull(savedStateHandle.get<String>("chatId"))

    private val _state = MutableStateFlow(ChatDetailUiState(currentUserId = authRepository.currentUserId()))
    val state: StateFlow<ChatDetailUiState> = _state.asStateFlow()

    private val mediaUrlRequests = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            chatRepository.observeMessages(chatId)
                .catch { e -> _state.update { it.copy(loading = false, message = e.message) } }
                .collect { list -> _state.update { it.copy(loading = false, messages = list) } }
        }
        viewModelScope.launch {
            (chatRepository.listChats() as? DataResult.Ok)?.value
                ?.firstOrNull { it.id == chatId }
                ?.let { c -> _state.update { it.copy(chat = c, muted = c.muted) } }
        }
        markRead()
    }

    fun onInputChange(value: String) = _state.update { it.copy(input = value) }

    fun markRead() {
        viewModelScope.launch { chatRepository.markRead(chatId) }
    }

    fun sendMessage() {
        val text = _state.value.input.trim()
        if (text.isEmpty()) return
        _state.update { it.copy(input = "") }
        viewModelScope.launch {
            report(chatRepository.sendMessage(chatId, MessageType.TEXT, text))
        }
    }

    fun sendConnectionRequest() {
        viewModelScope.launch {
            val r = connectionRepository.sendRequest(chatId)
            if (r is DataResult.Ok) _state.update { it.copy(requestPending = true, message = UiStrings.get(R.string.connection_request_sent)) }
            else report(r)
        }
    }

    fun toggleMute() {
        val newValue = !_state.value.muted
        viewModelScope.launch {
            val r = chatRepository.muteChat(chatId, newValue)
            if (r is DataResult.Ok) _state.update { it.copy(muted = newValue) } else report(r)
        }
    }

    fun endChat() = closing { chatRepository.endChat(chatId) }

    fun deleteChat() = closing { chatRepository.deleteChat(chatId) }

    fun block() {
        val userId = _state.value.otherUserId ?: return
        closing { safetyRepository.block(userId) }
    }

    fun report(reason: String, description: String, attachRecentMessages: Boolean) {
        val userId = _state.value.otherUserId ?: return
        viewModelScope.launch {
            val r = safetyRepository.report(
                reportedUserId = userId,
                chatId = chatId,
                reason = reason,
                description = description.ifBlank { null },
                attachRecentMessages = attachRecentMessages,
            )
            if (r is DataResult.Ok) _state.update { it.copy(message = UiStrings.get(R.string.report_submitted)) } else report(r)
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    /** Resolves a chat-media storage path (stored as the message content) to a signed display URL. */
    fun resolveMedia(path: String) {
        if (path.isBlank() || !mediaUrlRequests.add(path)) return
        viewModelScope.launch {
            val result = chatRepository.getMediaUrl(path)
            if (result is DataResult.Ok) {
                _state.update { it.copy(mediaUrls = it.mediaUrls + (path to result.value)) }
            }
            mediaUrlRequests.remove(path)
        }
    }

    fun refreshExpiredMedia() {
        val paths = _state.value.mediaUrls.keys.toList()
        _state.update { it.copy(mediaUrls = emptyMap()) }
        mediaUrlRequests.clear()
        paths.forEach { resolveMedia(it) }
    }

    private fun closing(block: suspend () -> DataResult<Unit>) {
        viewModelScope.launch {
            val r = block()
            if (r is DataResult.Ok) _state.update { it.copy(closed = true) } else report(r)
        }
    }

    private fun report(result: DataResult<Unit>) {
        if (result is DataResult.Err) _state.update { it.copy(message = result.message) }
    }
}
