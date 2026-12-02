package com.rakeshsamant.chatfriends.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OnboardingPrefs @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val key = booleanPreferencesKey("onboarding_completed")

    suspend fun isCompleted(): Boolean = dataStore.data.map { it[key] ?: false }.first()

    suspend fun setCompleted(value: Boolean) {
        dataStore.edit { it[key] = value }
    }
}
