package com.rakeshsamant.chatfriends

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.rakeshsamant.chatfriends.core.navigation.ChatFriendsNavHost
import com.rakeshsamant.chatfriends.core.ui.theme.ChatFriendsTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ChatFriendsTheme {
                ChatFriendsNavHost()
            }
        }
    }
}
