package com.rakeshsamant.chatfriends

import com.rakeshsamant.chatfriends.core.ui.UiStrings
import android.app.Application
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class ChatFriendsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Text produced outside Compose (ViewModels, repositories) is looked up through the app context.
        UiStrings.install { id, args -> getString(id, *args) }
    }
}
