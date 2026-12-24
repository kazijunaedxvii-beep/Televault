package com.example.audio

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.musicDataStore: DataStore<Preferences> by preferencesDataStore(name = "televault_music_player")

@Singleton
class MusicPlayerPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val SESSION_JSON = stringPreferencesKey("music_session_json")
    }

    val sessionFlow: Flow<PersistedMusicSession> = context.musicDataStore.data.map { prefs ->
        val raw = prefs[Keys.SESSION_JSON]
        if (raw.isNullOrBlank()) {
            PersistedMusicSession()
        } else {
            runCatching { json.decodeFromString<PersistedMusicSession>(raw) }
                .getOrElse { PersistedMusicSession() }
        }
    }

    suspend fun getSnapshot(): PersistedMusicSession = sessionFlow.first()

    suspend fun updateSession(transform: (PersistedMusicSession) -> PersistedMusicSession): PersistedMusicSession {
        var result = PersistedMusicSession()
        context.musicDataStore.edit { prefs ->
            val current = prefs[Keys.SESSION_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { raw -> runCatching { json.decodeFromString<PersistedMusicSession>(raw) }.getOrNull() }
                ?: PersistedMusicSession()
            result = transform(current)
            prefs[Keys.SESSION_JSON] = json.encodeToString(result)
        }
        return result
    }
}
