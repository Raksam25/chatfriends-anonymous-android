package com.rakeshsamant.chatfriends.feature.chat

import androidx.compose.foundation.layout.Arrangement
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rakeshsamant.chatfriends.feature.safety.BlockUserDialog
import com.rakeshsamant.chatfriends.feature.safety.ReportUserDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatDetailScreen(
    chatId: String,
    onBack: () -> Unit,
    onViewProfile: (userId: String) -> Unit,
    viewModel: ChatDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }
    var showBlock by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }

    LaunchedEffect(state.closed) { if (state.closed) onBack() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }
    LaunchedEffect(chatId, state.messages.size) { viewModel.markRead() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        @Composable
                        fun item(label: String, action: () -> Unit) = DropdownMenuItem(
                            text = { Text(label) },
                            onClick = { menuOpen = false; action() },
                        )
                        if (state.revealed) {
                            item(stringResource(R.string.view_profile)) { state.otherUserId?.let(onViewProfile) }
                        }
                        item(stringResource(R.string.send_connection_request)) { viewModel.sendConnectionRequest() }
                        item(stringResource(if (state.muted) R.string.unmute else R.string.mute)) { viewModel.toggleMute() }
                        item(stringResource(R.string.block)) { showBlock = true }
                        item(stringResource(R.string.report)) { showReport = true }
                        item(stringResource(R.string.end_chat)) { viewModel.endChat() }
                        item(stringResource(R.string.delete_chat)) { viewModel.deleteChat() }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier.imePadding(),
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Banner(state)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else if (state.messages.isEmpty()) {
                    Text(
                        stringResource(R.string.say_hi),
                        modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize(), reverseLayout = true) {
                        items(state.messages.asReversed(), key = { it.id }) { m ->
                            MessageBubble(
                                message = m,
                                isOwn = m.senderId == state.currentUserId,
                                mediaUrl = state.mediaUrls[m.content],
                                onResolveMedia = viewModel::resolveMedia,
                            )
                        }
                    }
                }
            }
            InputRow(
                value = state.input,
                onValueChange = viewModel::onInputChange,
                onSend = viewModel::sendMessage,
            )
        }
    }

    if (showBlock) {
        BlockUserDialog(
            onConfirm = { showBlock = false; viewModel.block() },
            onDismiss = { showBlock = false },
        )
    }
    if (showReport) {
        ReportUserDialog(
            onSubmit = { reason, desc, attach ->
                showReport = false
                viewModel.report(reason, desc, attach)
            },
            onDismiss = { showReport = false },
        )
    }
}

@Composable
private fun Banner(state: ChatDetailUiState) {
    val text = when {
        state.revealed -> stringResource(R.string.profiles_revealed)
        state.requestPending -> stringResource(R.string.connection_request_pending)
        else -> null
    } ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun InputRow(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(stringResource(R.string.message)) },
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onSend, enabled = value.isNotBlank()) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
        }
    }
}
