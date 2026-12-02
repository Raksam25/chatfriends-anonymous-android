package com.rakeshsamant.chatfriends.feature.onboarding

import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.domain.model.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val STEP_COUNT = 6

@Composable
fun OnboardingScreen(onComplete: () -> Unit) {
    val viewModel: OnboardingViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var step by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.completed) {
        if (state.completed) onComplete()
    }

    val canAdvance = when (step) {
        0 -> state.displayName.isNotBlank()
        1 -> state.interests.isNotEmpty()
        2 -> state.intents.isNotEmpty()
        else -> true
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LinearProgressIndicator(
                progress = { (step + 1) / STEP_COUNT.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (step) {
                    0 -> NameStep(state.displayName, viewModel::onDisplayNameChange)
                    1 -> InterestsStep(state.interests, viewModel::toggleInterest)
                    2 -> IntentsStep(state.intents, state.verificationRequested, state.verificationUrl, viewModel::toggleIntent)
                    3 -> PhotoStep(state.photoBytes, viewModel::setPhoto)
                    4 -> LocationStep(state.locationRationaleSeen, viewModel::onLocationRationaleAcknowledged)
                    else -> ConsentStep(state.consent, viewModel::onConsentChange)
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (step > 0) {
                    TextButton(onClick = { step-- }) { Text(stringResource(R.string.back)) }
                } else {
                    Row {}
                }
                if (step < STEP_COUNT - 1) {
                    Button(onClick = { step++ }, enabled = canAdvance) { Text(stringResource(R.string.next)) }
                } else {
                    Button(onClick = viewModel::complete, enabled = state.canComplete) {
                        if (state.loading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.finish))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NameStep(name: String, onChange: (String) -> Unit) {
    Text(stringResource(R.string.what_should_we_call_you), style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(
        value = name,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.display_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InterestsStep(selected: Set<String>, onToggle: (String) -> Unit) {
    Text(stringResource(R.string.pick_your_interests), style = MaterialTheme.typography.headlineSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SampleInterests.forEach { interest ->
            FilterChip(
                selected = interest in selected,
                onClick = { onToggle(interest) },
                label = { Text(interest) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntentsStep(selected: Set<Intent>, verificationRequested: Boolean, verificationUrl: String?, onToggle: (Intent) -> Unit) {
    Text(stringResource(R.string.what_are_you_here_for), style = MaterialTheme.typography.headlineSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Intent.offered.forEach { intent ->
            FilterChip(
                selected = intent in selected,
                onClick = { onToggle(intent) },
                label = { Text(intent.name.lowercase().replaceFirstChar { it.uppercase() }) },
            )
        }
    }
    if (Intent.DATING in selected) {
        Text(
            if (verificationRequested) stringResource(R.string.age_verification_started)
            else stringResource(R.string.dating_needs_verification),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        if (verificationUrl != null) {
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            OutlinedButton(onClick = { runCatching { uriHandler.openUri(verificationUrl) } }) { Text(stringResource(R.string.verify_my_age)) }
        }
    }
}

/**
 * Decodes and re-encodes the image so no EXIF metadata (including GPS location) survives into the
 * uploaded photo, which is shown to strangers in discovery.
 */
private fun stripExifAndReencode(bytes: ByteArray): ByteArray? {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    return java.io.ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        out.toByteArray()
    }
}

@Composable
private fun PhotoStep(photo: ByteArray?, onPhoto: (ByteArray?) -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            val bytes = runCatching {
                context.contentResolver.openInputStream(it)?.use { s -> s.readBytes() }
            }.getOrNull()?.let { stripExifAndReencode(it) }
            onPhoto(bytes)
        }
    }
    Text(stringResource(R.string.add_a_photo_optional), style = MaterialTheme.typography.headlineSmall)
    Text(
        if (photo != null) stringResource(R.string.photo_selected, photo.size / 1024) else stringResource(R.string.no_photo_selected),
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedButton(onClick = { launcher.launch("image/*") }) {
        Text(stringResource(if (photo != null) R.string.choose_different_photo else R.string.choose_photo))
    }
    if (photo != null) TextButton(onClick = { onPhoto(null) }) { Text(stringResource(R.string.remove)) }
}

@Composable
private fun LocationStep(seen: Boolean, onAcknowledge: () -> Unit) {
    Text(stringResource(R.string.location), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(R.string.location_rationale), style = MaterialTheme.typography.bodyLarge)
    OutlinedButton(onClick = onAcknowledge, enabled = !seen) {
        Text(stringResource(if (seen) R.string.understood else R.string.i_understand))
    }
}

@Composable
private fun ConsentStep(consent: Boolean, onChange: (Boolean) -> Unit) {
    Text(stringResource(R.string.almost_there), style = MaterialTheme.typography.headlineSmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = consent, onCheckedChange = onChange)
        Text(stringResource(R.string.consent_body), style = MaterialTheme.typography.bodyMedium)
    }
}
