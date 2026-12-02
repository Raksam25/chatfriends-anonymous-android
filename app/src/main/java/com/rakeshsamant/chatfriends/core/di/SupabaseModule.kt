package com.rakeshsamant.chatfriends.core.di

import com.rakeshsamant.chatfriends.BuildConfig
import com.rakeshsamant.chatfriends.data.local.secure.AesGcmTextCipher
import com.rakeshsamant.chatfriends.data.local.secure.EncryptedSessionManager
import com.rakeshsamant.chatfriends.data.local.secure.KeystoreKeys
import com.rakeshsamant.chatfriends.data.local.secure.TextCipher
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

@Module
@InstallIn(SingletonComponent::class)
object SupabaseModule {

    @Provides
    @Singleton
    fun provideSupabaseClient(sessionManager: EncryptedSessionManager): SupabaseClient =
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_ANON_KEY,
        ) {
            // Default (10s) is too short for multi-step Edge Functions like delete-account
            // (evidence snapshot, storage cleanup, cascading deletes, auth user removal).
            requestTimeout = 30.seconds
            install(Auth) {
                this.sessionManager = sessionManager
            }
            install(Postgrest) {
                serializer = KotlinXSerializer(kotlinx.serialization.json.Json {
                    ignoreUnknownKeys = true
                    encodeDefaults = true
                    explicitNulls = true
                })
            }
            install(Realtime)
            install(Storage)
            install(Functions)
        }

    /** One Keystore-backed key protects everything we persist: the auth session and the cached chat text. */
    @Provides
    @Singleton
    fun provideTextCipher(): TextCipher {
        val key by lazy { KeystoreKeys.getOrCreate("chatfriends_data_key") }
        return AesGcmTextCipher { key }
    }

    @Provides
    @Singleton
    fun provideSessionManager(@ApplicationContext context: Context, cipher: TextCipher): EncryptedSessionManager =
        EncryptedSessionManager(context, cipher)

    @Provides fun provideAuth(client: SupabaseClient): Auth = client.pluginManager.getPlugin(Auth)
    @Provides fun providePostgrest(client: SupabaseClient): Postgrest = client.pluginManager.getPlugin(Postgrest)
    @Provides fun provideRealtime(client: SupabaseClient): Realtime = client.pluginManager.getPlugin(Realtime)
    @Provides fun provideStorage(client: SupabaseClient): Storage = client.pluginManager.getPlugin(Storage)
    @Provides fun provideFunctions(client: SupabaseClient): Functions = client.pluginManager.getPlugin(Functions)
}
