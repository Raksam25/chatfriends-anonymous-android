package com.rakeshsamant.chatfriends.feature.randomchat

import com.rakeshsamant.chatfriends.data.repository.ChatRepository
import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.data.repository.DiscoveryRepository
import com.rakeshsamant.chatfriends.domain.model.DiscoveryType
import com.rakeshsamant.chatfriends.domain.model.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

data class RandomChatUiState(
    val selectedIntents: Set<Intent> = setOf(Intent.FRIENDSHIP),
    val searching: Boolean = false,
    val error: String? = null,
)

private val PollInterval = 3.seconds

@HiltViewModel
class RandomChatViewModel @Inject constructor(
    private val discovery: DiscoveryRepository,
    private val chats: ChatRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RandomChatUiState())
    val state: StateFlow<RandomChatUiState> = _state.asStateFlow()

    private val _matched = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val matched: SharedFlow<String> = _matched.asSharedFlow()

    private var searchJob: Job? = null

    fun toggleIntent(intent: Intent) = _state.update {
        val next = if (intent in it.selectedIntents) it.selectedIntents - intent else it.selectedIntents + intent
        it.copy(selectedIntents = next, error = null)
    }

    fun start() {
        val intents = _state.value.selectedIntents
        if (intents.isEmpty() || searchJob?.isActive == true) return
        _state.update { it.copy(searching = true, error = null) }
        searchJob = viewModelScope.launch {
            // Chats this user was already in before this search started, so a chat that shows up
            // mid-search can only be the new match (possibly created by someone else's call, which
            // never tells this client directly - list_chats is how we find out).
            val chatsBeforeResult = chats.listChats()
            if (chatsBeforeResult is DataResult.Err) {
                _state.update { it.copy(searching = false, error = chatsBeforeResult.message) }
                return@launch
            }
            val chatsBefore = (chatsBeforeResult as DataResult.Ok).value.map { it.id }.toSet()
            while (isActive) {
                // Check for a new chat BEFORE re-queuing, so a match created by someone else's
                // call is found without re-upserting (which could cause a double match).
                val newChatId = (chats.listChats() as? DataResult.Ok)?.value
                    ?.firstOrNull { it.id !in chatsBefore && it.discoveryType == DiscoveryType.RANDOM }
                    ?.id
                if (newChatId != null) {
                    _state.update { it.copy(searching = false) }
                    _matched.emit(newChatId)
                    return@launch
                }
                when (val res = discovery.startRandomMatch(intents.toList())) {
                    is DataResult.Ok -> {
                        val chatId = res.value
                        if (chatId != null) {
                            _state.update { it.copy(searching = false) }
                            _matched.emit(chatId)
                            return@launch
                        }
                    }
                    is DataResult.Err -> {
                        _state.update { it.copy(searching = false, error = res.message) }
                        return@launch
                    }
                }
                delay(PollInterval)
            }
        }
    }

    fun cancel() {
        searchJob?.cancel()
        searchJob = null
        _state.update { it.copy(searching = false) }
        viewModelScope.launch { discovery.stopRandomMatch() }
    }

    /** Skip = leave the queue, then re-enter it. */
    fun skip() {
        searchJob?.cancel()
        searchJob = null
        viewModelScope.launch {
            discovery.stopRandomMatch()
            start()
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }
}
