package com.rakeshsamant.chatfriends.feature.chat

import androidx.compose.foundation.layout.Arrangement
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageStatus
import com.rakeshsamant.chatfriends.domain.model.MessageType
import coil.compose.AsyncImage

@Composable
fun MessageBubble(
    message: Message,
    isOwn: Boolean,
    mediaUrl: String? = null,
    onResolveMedia: (path: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val bg = if (isOwn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (isOwn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(
        topStart = 16.dp, topEnd = 16.dp,
        bottomStart = if (isOwn) 16.dp else 4.dp,
        bottomEnd = if (isOwn) 4.dp else 16.dp,
    )
    Box(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        contentAlignment = if (isOwn) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(shape = shape, color = bg, contentColor = fg) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 280.dp)) {
                when (message.type) {
                    MessageType.TEXT -> Text(message.content, style = MaterialTheme.typography.bodyLarge)
                    MessageType.IMAGE -> ChatImage(message.content, mediaUrl, onResolveMedia)
                    MessageType.VOICE -> MediaLabel(Icons.Filled.Mic, stringResource(R.string.voice_message))
                }
                Row(
                    Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        formatTimestamp(message.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = fg.copy(alpha = 0.7f),
                    )
                    if (isOwn) StatusIcon(message.status, fg)
                }
            }
        }
    }
}

/** [path] is the chat-media storage path (message.content); [url] is its resolved signed URL, if ready. */
@Composable
private fun ChatImage(path: String, url: String?, onResolveMedia: (String) -> Unit) {
    LaunchedEffect(path) { onResolveMedia(path) }
    if (url != null) {
        AsyncImage(
            model = url,
            contentDescription = stringResource(R.string.photo),
            contentScale = ContentScale.Crop,
            modifier = Modifier.heightIn(max = 240.dp),
        )
    } else {
        MediaLabel(Icons.Filled.Image, stringResource(R.string.photo))
    }
}

@Composable
private fun MediaLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun StatusIcon(status: MessageStatus, base: Color) {
    val (icon, tint) = when (status) {
        MessageStatus.SENDING -> Icons.Filled.Schedule to base.copy(alpha = 0.7f)
        MessageStatus.SENT -> Icons.Filled.Done to base.copy(alpha = 0.7f)
        MessageStatus.DELIVERED -> Icons.Filled.DoneAll to base.copy(alpha = 0.7f)
        MessageStatus.READ -> Icons.Filled.DoneAll to MaterialTheme.colorScheme.secondary
        MessageStatus.FAILED -> Icons.Filled.ErrorOutline to MaterialTheme.colorScheme.error
    }
    Icon(icon, contentDescription = status.name.lowercase(), tint = tint, modifier = Modifier.size(14.dp))
}
