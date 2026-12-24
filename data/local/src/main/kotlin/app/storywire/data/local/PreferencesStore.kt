package app.storywire.data.local

import android.content.Context
import app.storywire.model.ShakeSettings
import app.storywire.model.TransportSettings
import app.storywire.model.ShakeSensitivity
import androidx.datastore.preferences.core.intPreferencesKey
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

internal val Context.settingsDataStore: androidx.datastore.core.DataStore<Preferences> by preferencesDataStore("settings")

/** Small key/value app preferences backed by DataStore. Not a relational store. */
class PreferencesStore(private val context: Context) {
    val books = BookPlaybackPreferences(context.settingsDataStore)
    val shakeSettings: Flow<ShakeSettings> = context.settingsDataStore.data.map { prefs ->
        ShakeSettings(
            enabled = prefs[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] ?: false,
            sensitivity = ShakeSensitivity.entries.firstOrNull { it.name == prefs[Keys.SHAKE_SENSITIVITY] }
                ?: ShakeSensitivity.MEDIUM,
            extraMinutes = prefs[Keys.SHAKE_MINUTES]?.takeIf { it in ShakeSettings.extensions } ?: 0,
            vibrate = prefs[Keys.SHAKE_VIBRATE] ?: false,
            resumeAfterExpiry = prefs[Keys.SHAKE_RESUME] ?: false,
        )
    }

    suspend fun setShakeSettings(settings: ShakeSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] = settings.enabled
            prefs[Keys.SHAKE_SENSITIVITY] = settings.sensitivity.name
            prefs[Keys.SHAKE_MINUTES] = settings.extraMinutes
            prefs[Keys.SHAKE_VIBRATE] = settings.vibrate
            prefs[Keys.SHAKE_RESUME] = settings.resumeAfterExpiry
        }
    }


    private object Keys {
        val SHOW_FINISH_TIMES = booleanPreferencesKey("show_finish_times")
        val DEFAULT_SPEED = floatPreferencesKey("default_speed")
        val SKIP_INTERVAL_MS = longPreferencesKey("skip_interval_ms")
        val FORWARD = longPreferencesKey("forward_ms")
        val HEADSET_SKIP = booleanPreferencesKey("headset_skip")
        val BLUETOOTH = booleanPreferencesKey("bluetooth_resume")
        val THEME = stringPreferencesKey("theme")
        val RESET_SLEEP_TIMER_ON_MOVEMENT = booleanPreferencesKey("reset_sleep_timer_on_movement")
        val SHAKE_SENSITIVITY = stringPreferencesKey("shake_sensitivity")
        val SHAKE_MINUTES = intPreferencesKey("shake_minutes")
        val SHAKE_VIBRATE = booleanPreferencesKey("shake_vibrate")
        val SHAKE_RESUME = booleanPreferencesKey("shake_resume")
        val CONTEXT_REWIND_ENABLED = booleanPreferencesKey("context_rewind_enabled")
    }

    val showFinishTimes: Flow<Boolean> = context.settingsDataStore.data.map { it[Keys.SHOW_FINISH_TIMES] ?: false }

    suspend fun setShowFinishTimes(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SHOW_FINISH_TIMES] = enabled }
    }

    val defaultSpeed: Flow<Float> = context.settingsDataStore.data.map { it[Keys.DEFAULT_SPEED] ?: 1.0f }

    val skipIntervalMs: Flow<Long> = context.settingsDataStore.data.map { it[Keys.SKIP_INTERVAL_MS] ?: 30_000L }
    val transport = context.settingsDataStore.data.map { prefs ->
        val back = prefs[Keys.SKIP_INTERVAL_MS] ?: 30_000L
        TransportSettings(
            backMs = back,
            forwardMs = prefs[Keys.FORWARD] ?: back,
            skipInsteadOfParts = prefs[Keys.HEADSET_SKIP] ?: false,
            resumeBluetooth = prefs[Keys.BLUETOOTH] ?: false,
        )
    }

    suspend fun setTransport(value: TransportSettings) {
        context.settingsDataStore.edit {
            it[Keys.SKIP_INTERVAL_MS] = value.backMs
            it[Keys.FORWARD] = value.forwardMs
            it[Keys.HEADSET_SKIP] = value.skipInsteadOfParts
            it[Keys.BLUETOOTH] = value.resumeBluetooth
        }
    }


    val theme: Flow<ThemeMode> = context.settingsDataStore.data.map { ThemeMode.from(it[Keys.THEME]) }

    val resetSleepTimerOnMovement: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] ?: false }

    val contextRewindEnabled: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.CONTEXT_REWIND_ENABLED] ?: true }

    suspend fun setDefaultSpeed(speed: Float) {
        context.settingsDataStore.edit { it[Keys.DEFAULT_SPEED] = speed }
    }

    suspend fun setSkipIntervalMs(ms: Long) {
        context.settingsDataStore.edit { it[Keys.SKIP_INTERVAL_MS] = ms }
    }

    suspend fun setTheme(theme: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setResetSleepTimerOnMovement(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.RESET_SLEEP_TIMER_ON_MOVEMENT] = enabled }
    }

    suspend fun setContextRewindEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.CONTEXT_REWIND_ENABLED] = enabled }
    }
}
