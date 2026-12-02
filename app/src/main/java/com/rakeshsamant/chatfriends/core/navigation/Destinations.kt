package com.rakeshsamant.chatfriends.core.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.ui.graphics.vector.ImageVector

object Routes {
    const val AUTH = "auth"
    const val ONBOARDING = "onboarding"
    const val DISCOVER = "discover"
    const val RANDOM = "random"
    const val CHATS = "chats"
    const val CONNECTIONS = "connections"
    const val PROFILE = "profile"
    const val BLOCKED_USERS = "blockedUsers"

    const val CHAT_DETAIL = "chat/{chatId}"
    fun chatDetail(chatId: String) = "chat/$chatId"

    const val PROFILE_VIEW = "profileView/{userId}"
    fun profileView(userId: String) = "profileView/$userId"
}

enum class TopTab(val route: String, val labelRes: Int, val icon: ImageVector) {
    Discover(Routes.DISCOVER, com.rakeshsamant.chatfriends.R.string.tab_discover, Icons.Filled.Explore),
    Random(Routes.RANDOM, com.rakeshsamant.chatfriends.R.string.tab_random, Icons.Filled.Shuffle),
    Chats(Routes.CHATS, com.rakeshsamant.chatfriends.R.string.tab_chats, Icons.Filled.Chat),
    Connections(Routes.CONNECTIONS, com.rakeshsamant.chatfriends.R.string.tab_connections, Icons.Filled.Group),
    Profile(Routes.PROFILE, com.rakeshsamant.chatfriends.R.string.tab_profile, Icons.Filled.Person),
}
