package com.rakeshsamant.chatfriends.feature.safety

import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import com.rakeshsamant.chatfriends.data.repository.SafetyRepository
import com.rakeshsamant.chatfriends.domain.model.BlockedUser
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BlockedUsersUiState(
    val loading: Boolean = true,
    val users: List<BlockedUser> = emptyList(),
    val error: String? = null,
)

@HiltViewModel
class BlockedUsersViewModel @Inject constructor(
    private val safetyRepository: SafetyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(BlockedUsersUiState())
    val state: StateFlow<BlockedUsersUiState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            when (val r = safetyRepository.listBlocked()) {
                is DataResult.Ok -> _state.update { BlockedUsersUiState(loading = false, users = r.value) }
                is DataResult.Err -> _state.update { it.copy(loading = false, error = r.message) }
            }
        }
    }

    fun unblock(userId: String) {
        viewModelScope.launch {
            when (val r = safetyRepository.unblock(userId)) {
                is DataResult.Ok -> refresh()
                is DataResult.Err -> _state.update { it.copy(error = r.message) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedUsersScreen(onBack: () -> Unit, viewModel: BlockedUsersViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var toUnblock by remember { mutableStateOf<BlockedUser?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.blocked_users)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.users.isEmpty() -> Text(
                    state.error ?: stringResource(R.string.no_blocked_users),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    color = if (state.error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    state.error?.let { msg ->
                        item {
                            Text(
                                msg,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    items(state.users, key = { it.userId }) { user ->
                        ListItem(
                            headlineContent = { Text(user.alias) },
                            supportingContent = user.blockedAt?.let { at ->
                                { Text(stringResource(R.string.blocked_on, at.take(10))) }
                            },
                            trailingContent = {
                                TextButton(onClick = { toUnblock = user }) { Text(stringResource(R.string.unblock)) }
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    toUnblock?.let { user ->
        AlertDialog(
            onDismissRequest = { toUnblock = null },
            title = { Text(stringResource(R.string.unblock_user_title, user.alias)) },
            text = { Text(stringResource(R.string.they_may_be_able_to)) },
            confirmButton = {
                TextButton(onClick = { viewModel.unblock(user.userId); toUnblock = null }) { Text(stringResource(R.string.unblock)) }
            },
            dismissButton = { TextButton(onClick = { toUnblock = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
