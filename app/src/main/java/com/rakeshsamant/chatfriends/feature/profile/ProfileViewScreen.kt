package com.rakeshsamant.chatfriends.feature.profile

import com.rakeshsamant.chatfriends.data.repository.DataResult
import com.rakeshsamant.chatfriends.core.ui.UiStrings
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import com.rakeshsamant.chatfriends.data.repository.ProfileRepository
import com.rakeshsamant.chatfriends.data.repository.SafetyRepository
import com.rakeshsamant.chatfriends.feature.safety.BlockUserDialog
import com.rakeshsamant.chatfriends.feature.safety.ReportUserDialog
import com.rakeshsamant.chatfriends.domain.model.Profile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileViewUiState(
    val loading: Boolean = true,
    val profile: Profile? = null,
    val error: String? = null,
    val message: String? = null,
    val blocked: Boolean = false,
)

@HiltViewModel
class ProfileViewViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val safetyRepository: SafetyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ProfileViewUiState())
    val state: StateFlow<ProfileViewUiState> = _state.asStateFlow()

    fun load(userId: String) {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val r = profileRepository.getProfile(userId)) {
                is DataResult.Ok -> _state.update { ProfileViewUiState(loading = false, profile = r.value) }
                is DataResult.Err -> _state.update { it.copy(loading = false, error = r.message) }
            }
        }
    }

    fun block(userId: String) {
        viewModelScope.launch {
            when (val r = safetyRepository.block(userId)) {
                is DataResult.Ok -> _state.update { it.copy(blocked = true) }
                is DataResult.Err -> _state.update { it.copy(message = r.message) }
            }
        }
    }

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
                it.copy(message = if (r is DataResult.Err) r.message else UiStrings.get(R.string.report_submitted))
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileViewScreen(userId: String, onBack: () -> Unit) {
    val viewModel: ProfileViewViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    var menuOpen by remember { mutableStateOf(false) }
    var showBlock by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(userId) { viewModel.load(userId) }
    LaunchedEffect(state.blocked) { if (state.blocked) onBack() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(state.profile?.displayName ?: stringResource(R.string.tab_profile)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (state.profile != null) {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.report)) },
                                    onClick = { menuOpen = false; showReport = true },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.block)) },
                                    onClick = { menuOpen = false; showBlock = true },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val profile = state.profile
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            profile == null -> Column(
                Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(state.error ?: stringResource(R.string.profile_unavailable), color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { viewModel.load(userId) }) { Text(stringResource(R.string.retry)) }
            }
            else -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsyncImage(
                    model = profile.photoUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(120.dp)
                        .clip(CircleShape)
                        .align(Alignment.CenterHorizontally),
                )
                Text(
                    profile.displayName + if (profile.verified) " (" + stringResource(R.string.verified_suffix) + ")" else "",
                    style = MaterialTheme.typography.headlineSmall,
                )
                val place = listOfNotNull(profile.city, profile.country).joinToString(", ")
                if (place.isNotBlank()) Text(place, style = MaterialTheme.typography.bodyMedium)
                profile.bio?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                if (profile.interests.isNotEmpty()) {
                    Text(stringResource(R.string.interests), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        profile.interests.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
                    }
                }
                if (profile.intents.isNotEmpty()) {
                    Text(stringResource(R.string.looking_for), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        profile.intents.forEach { AssistChip(onClick = {}, label = { Text(it.label()) }) }
                    }
                }
            }
        }
    }
    if (showBlock) {
        BlockUserDialog(
            onConfirm = { showBlock = false; viewModel.block(userId) },
            onDismiss = { showBlock = false },
        )
    }
    if (showReport) {
        ReportUserDialog(
            showAttachOption = false,
            onSubmit = { reason, description, _ ->
                showReport = false
                viewModel.report(userId, reason, description)
            },
            onDismiss = { showReport = false },
        )
    }
}
