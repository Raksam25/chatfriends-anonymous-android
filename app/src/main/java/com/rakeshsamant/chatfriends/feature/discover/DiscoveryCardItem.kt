package com.rakeshsamant.chatfriends.feature.discover

import com.rakeshsamant.chatfriends.domain.model.DiscoveryCard
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoveryCardItem(
    card: DiscoveryCard,
    starting: Boolean,
    onStartConversation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(56.dp).clip(CircleShape),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    if (card.photoUrl != null) {
                        AsyncImage(
                            model = card.photoUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.padding(12.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(card.temporaryAlias, style = MaterialTheme.typography.titleMedium)
                    Text(
                        card.distanceBand,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (card.sharedInterests.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    card.sharedInterests.forEach { SuggestionChip(onClick = {}, label = { Text(it) }) }
                }
            }
            if (card.intents.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    card.intents.forEach {
                        AssistChip(onClick = {}, label = { Text(it.label()) })
                    }
                }
            }
            Button(onClick = onStartConversation, enabled = !starting, modifier = Modifier.fillMaxWidth()) {
                if (starting) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.start_conversation))
                }
            }
        }
    }
}

internal fun com.rakeshsamant.chatfriends.domain.model.Intent.label(): String =
    name.lowercase().replaceFirstChar { it.uppercase() }.replace('_', ' ')
