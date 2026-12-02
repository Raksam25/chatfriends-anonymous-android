package com.rakeshsamant.chatfriends.feature.connections

import androidx.compose.foundation.ExperimentalFoundationApi
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.rakeshsamant.chatfriends.domain.model.Connection
import com.rakeshsamant.chatfriends.feature.safety.BlockUserDialog
import com.rakeshsamant.chatfriends.feature.safety.ReportUserDialog

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectionsScreen(
    modifier: Modifier = Modifier,
    onOpenChat: (chatId: String) -> Unit,
    onViewProfile: (userId: String) -> Unit,
) {
    val viewModel: ConnectionsViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var toRemove by remember { mutableStateOf<Connection?>(null) }
    var toBlock by remember { mutableStateOf<Connection?>(null) }
    var toReport by remember { mutableStateOf<Connection?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            viewModel.noticeShown()
        }
    }

    Box(modifier.fillMaxSize()) {
        if (state.loading) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        } else if (state.requests.isEmpty() && state.connections.isEmpty()) {
            Text(
                state.error ?: stringResource(R.string.no_connections_yet),
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                if (state.requests.isNotEmpty()) {
                    item { Header(stringResource(R.string.pending_requests)) }
                    items(state.requests, key = { "req-" + it.id }) { req ->
                        val chatId = req.chatId
                        Column {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.connection_request)) },
                                supportingContent = { Text(stringResource(R.string.someone_from_chat_wants_to)) },
                                modifier = if (chatId != null) {
                                    Modifier.combinedClickable(onClick = { onOpenChat(chatId) })
                                } else {
                                    Modifier
                                },
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(onClick = { viewModel.accept(req.id) }) { Text(stringResource(R.string.accept)) }
                                OutlinedButton(onClick = { viewModel.reject(req.id) }) { Text(stringResource(R.string.reject)) }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                if (state.connections.isNotEmpty()) {
                    item { Header(stringResource(R.string.tab_connections)) }
                    items(state.connections, key = { "conn-" + it.id }) { c ->
                        ConnectionRow(
                            connection = c,
                            onClick = {
                                val chatId = state.chatIdByUser[c.otherUserId]
                                if (chatId != null) onOpenChat(chatId) else onViewProfile(c.otherUserId)
                            },
                            onRemove = { toRemove = c },
                            onBlock = { toBlock = c },
                            onReport = { toReport = c },
                        )
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    toBlock?.let { c ->
        BlockUserDialog(
            onConfirm = { viewModel.block(c.otherUserId); toBlock = null },
            onDismiss = { toBlock = null },
        )
    }
    toReport?.let { c ->
        ReportUserDialog(
            showAttachOption = false,
            onSubmit = { reason, description, _ ->
                viewModel.report(c.otherUserId, reason, description)
                toReport = null
            },
            onDismiss = { toReport = null },
        )
    }

    toRemove?.let { c ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text(stringResource(R.string.remove_connection)) },
            text = { Text(stringResource(R.string.remove_from_connections, c.otherDisplayName)) },
            confirmButton = {
                TextButton(onClick = { viewModel.remove(c.id); toRemove = null }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Header(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConnectionRow(
    connection: Connection,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onBlock: () -> Unit,
    onReport: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Column {
        ListItem(
            headlineContent = { Text(connection.otherDisplayName) },
            supportingContent = { Text(connection.connectionType.name.lowercase().replaceFirstChar { it.uppercase() }) },
            trailingContent = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.remove)) }, onClick = { menu = false; onRemove() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.report)) }, onClick = { menu = false; onReport() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.block)) }, onClick = { menu = false; onBlock() })
                    }
                }
            },
            modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onRemove),
        )
        HorizontalDivider()
    }
}
