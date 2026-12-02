package com.rakeshsamant.chatfriends.feature.profile

import com.rakeshsamant.chatfriends.core.ui.components.PrivacyPolicyLink
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import com.rakeshsamant.chatfriends.domain.model.Gender
import com.rakeshsamant.chatfriends.domain.model.Intent
import com.rakeshsamant.chatfriends.domain.model.ProfileVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    modifier: Modifier = Modifier,
    onOpenBlockedUsers: () -> Unit,
    onSignedOut: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.signedOut) {
        if (state.signedOut) onSignedOut()
    }

    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    val profile = state.profile
    val prefs = state.prefs

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.my_profile), style = MaterialTheme.typography.headlineSmall)

        if (profile == null) {
            Text(state.error ?: stringResource(R.string.profile_unavailable), color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = viewModel::load) { Text(stringResource(R.string.retry)) }
        } else {
            AsyncImage(
                model = profile.photoUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .align(Alignment.CenterHorizontally),
            )
            OutlinedTextField(
                value = profile.displayName,
                onValueChange = viewModel::onDisplayNameChange,
                label = { Text(stringResource(R.string.display_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = profile.bio.orEmpty(),
                onValueChange = viewModel::onBioChange,
                label = { Text(stringResource(R.string.bio)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = profile.city.orEmpty(),
                onValueChange = viewModel::onCityChange,
                label = { Text(stringResource(R.string.city)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (profile.interests.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profile.interests.forEach { FilterChip(selected = true, onClick = {}, label = { Text(it) }) }
                }
            }

            HorizontalDivider()
            Text(stringResource(R.string.privacy), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.who_can_see_your_full), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfileVisibility.entries.forEach { v ->
                    FilterChip(
                        selected = profile.visibility == v,
                        onClick = { viewModel.onVisibilityChange(v) },
                        label = { Text(v.label()) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.appear_in_discovery), modifier = Modifier.weight(1f))
                Switch(checked = prefs.onlineDiscoveryEnabled, onCheckedChange = viewModel::onOnlineDiscoveryChange)
            }
            OutlinedButton(onClick = onOpenBlockedUsers, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.blocked_users))
            }

            HorizontalDivider()
            Text(stringResource(R.string.discovery_preferences), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.radius), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RadiusOptionsMeters.forEach { m ->
                    FilterChip(
                        selected = prefs.radiusMeters == m,
                        onClick = { viewModel.onRadiusChange(m) },
                        label = { Text(if (m < 1000) "$m m" else "${m / 1000} km") },
                    )
                }
            }
            Text(stringResource(R.string.age_range_prefs, prefs.ageMin, prefs.ageMax), style = MaterialTheme.typography.labelLarge)
            RangeSlider(
                value = prefs.ageMin.toFloat()..prefs.ageMax.toFloat(),
                onValueChange = { viewModel.onAgeRangeChange(it.start.toInt(), it.endInclusive.toInt()) },
                valueRange = 18f..99f,
            )
            Text(stringResource(R.string.languages), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguageOptions.forEach { l ->
                    FilterChip(
                        selected = l in prefs.preferredLanguages,
                        onClick = { viewModel.toggleLanguage(l) },
                        label = { Text(l) },
                    )
                }
            }
            Text(stringResource(R.string.preferred_genders), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Gender.entries.forEach { g ->
                    FilterChip(
                        selected = g in prefs.preferredGenders,
                        onClick = { viewModel.toggleGender(g) },
                        label = { Text(g.label()) },
                    )
                }
            }
            Text(stringResource(R.string.active_intents), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Intent.offered.forEach { i ->
                    FilterChip(
                        selected = i in prefs.activeIntents,
                        onClick = { viewModel.toggleActiveIntent(i) },
                        label = { Text(i.label()) },
                    )
                }
            }

            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }

            Button(
                onClick = viewModel::save,
                enabled = state.dirty && !state.saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.save_changes))
            }
        }

        HorizontalDivider()
        PrivacyPolicyLink()
        OutlinedButton(onClick = viewModel::signOut, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sign_out)) }
        Button(
            onClick = viewModel::requestDelete,
            enabled = !state.deleting,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.delete_account)) }
    }

    if (state.showDeleteDialog) {
        var password by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text(stringResource(R.string.delete_account_2)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.this_permanently_deletes_your_profile))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.enter_your_password_to_confirm)) },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.confirmDelete(password).also { password = "" } },
                    enabled = password.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { password = ""; viewModel.dismissDelete() }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

internal fun Enum<*>.label(): String =
    name.lowercase().split('_').joinToString(" ").replaceFirstChar { it.uppercase() }
