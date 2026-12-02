package com.rakeshsamant.chatfriends.core.di

import com.rakeshsamant.chatfriends.data.local.ChatFriendsDatabase
import com.rakeshsamant.chatfriends.data.local.MessageDao
import com.rakeshsamant.chatfriends.data.repository.AuthRepository
import com.rakeshsamant.chatfriends.data.repository.AuthRepositoryImpl
import com.rakeshsamant.chatfriends.data.repository.ChatRepository
import com.rakeshsamant.chatfriends.data.repository.ChatRepositoryImpl
import com.rakeshsamant.chatfriends.data.repository.ConnectionRepository
import com.rakeshsamant.chatfriends.data.repository.ConnectionRepositoryImpl
import com.rakeshsamant.chatfriends.data.repository.DiscoveryRepository
import com.rakeshsamant.chatfriends.data.repository.DiscoveryRepositoryImpl
import com.rakeshsamant.chatfriends.data.repository.ProfileRepository
import com.rakeshsamant.chatfriends.data.repository.ProfileRepositoryImpl
import com.rakeshsamant.chatfriends.data.repository.SafetyRepository
import com.rakeshsamant.chatfriends.data.repository.SafetyRepositoryImpl
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private val Context.onboardingDataStore: DataStore<Preferences> by preferencesDataStore(name = "onboarding_prefs")

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds @Singleton abstract fun bindAuth(impl: AuthRepositoryImpl): AuthRepository
    @Binds @Singleton abstract fun bindProfile(impl: ProfileRepositoryImpl): ProfileRepository
    @Binds @Singleton abstract fun bindDiscovery(impl: DiscoveryRepositoryImpl): DiscoveryRepository
    @Binds @Singleton abstract fun bindChat(impl: ChatRepositoryImpl): ChatRepository
    @Binds @Singleton abstract fun bindConnection(impl: ConnectionRepositoryImpl): ConnectionRepository
    @Binds @Singleton abstract fun bindSafety(impl: SafetyRepositoryImpl): SafetyRepository

    companion object {
        @Provides
        @Singleton
        fun provideDatabase(@ApplicationContext context: Context): ChatFriendsDatabase =
            Room.databaseBuilder(context, ChatFriendsDatabase::class.java, "chatfriends.db")
                .fallbackToDestructiveMigration()
                .build()

        @Provides
        fun provideMessageDao(db: ChatFriendsDatabase): MessageDao = db.messageDao()

        @Provides
        @Singleton
        fun provideOnboardingDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            context.onboardingDataStore
    }
}
