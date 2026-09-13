package com.omnitome.data.local

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    companion object {
        fun from(value: String?): ThemeMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

/** Small key/value app preferences backed by DataStore. Not a relational store. */
class PreferencesStore(private val context: Context) {

    private val Context.dataStore: androidx.datastore.core.DataStore<Preferences> by preferencesDataStore("settings")

    private object Keys {
        val DEFAULT_SPEED = floatPreferencesKey("default_speed")
        val SKIP_INTERVAL_MS = longPreferencesKey("skip_interval_ms")
        val THEME = stringPreferencesKey("theme")
        val RESET_SLEEP_TIMER_ON_MOVEMENT = booleanPreferencesKey("reset_sleep_timer_on_movement")
        val CONTEXT_REWIND_ENABLED = booleanPreferencesKey("context_rewind_enabled")
    }

    val defaultSpeed: Flow<Float> = context.dataStore.data.map { it[Keys.DEFAULT_SPEED] ?: 1.0f }

    val skipIntervalMs: Flow<Long> = context.dataStore.data.map { it[Keys.SKIP_INTERVAL_MS] ?: 30_000L }

    val theme: Flow<ThemeMode> = context.dataStore.data.map { ThemeMode.from(it[Keys.THEME]) }

    val resetSleepTimerOnMovement: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] ?: false }

    val contextRewindEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.CONTEXT_REWIND_ENABLED] ?: true }

    suspend fun setDefaultSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.DEFAULT_SPEED] = speed }
    }

    suspend fun setSkipIntervalMs(ms: Long) {
        context.dataStore.edit { it[Keys.SKIP_INTERVAL_MS] = ms }
    }

    suspend fun setTheme(theme: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setResetSleepTimerOnMovement(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] = enabled }
    }

    suspend fun setContextRewindEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CONTEXT_REWIND_ENABLED] = enabled }
    }
}
