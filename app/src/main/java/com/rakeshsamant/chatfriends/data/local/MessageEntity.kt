package com.rakeshsamant.chatfriends.data.local

import com.rakeshsamant.chatfriends.domain.model.Message
import com.rakeshsamant.chatfriends.domain.model.MessageStatus
import com.rakeshsamant.chatfriends.domain.model.MessageType
import com.rakeshsamant.chatfriends.data.local.secure.TextCipher
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "messages", indices = [Index("chatId", "createdAt")])
data class MessageEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val senderId: String,
    val type: String,
    val content: String,
    val createdAt: String,
    val status: String,
)

/**
 * The chat text is encrypted at rest ([TextCipher]). Returns null when the stored value cannot be
 * decrypted (key gone, tampering, or a row written before encryption existed): the cache is
 * disposable, so such a row is simply treated as absent and re-fetched from the server.
 */
fun MessageEntity.toDomain(cipher: TextCipher): Message? {
    val plain = cipher.decrypt(content) ?: return null
    return Message(
        id = id,
        chatId = chatId,
        senderId = senderId,
        type = runCatching { MessageType.valueOf(type) }.getOrDefault(MessageType.TEXT),
        content = plain,
        createdAt = createdAt,
        status = runCatching { MessageStatus.valueOf(status) }.getOrDefault(MessageStatus.SENT),
    )
}

fun Message.toEntity(cipher: TextCipher) = MessageEntity(
    id = id,
    chatId = chatId,
    senderId = senderId,
    type = type.name,
    content = cipher.encrypt(content),
    createdAt = createdAt,
    status = status.name,
)
