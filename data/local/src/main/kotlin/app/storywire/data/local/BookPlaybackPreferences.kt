package app.storywire.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class SleepPosition(val partIndex: Int, val offsetMs: Long)

data class SleepRecovery(
    val start: SleepPosition,
    val stop: SleepPosition? = null,
    val elapsedMs: Long? = null,
    val dismissed: Boolean = false,
)

/** One replaceable timer checkpoint per catalog book, separate from personal bookmarks. */
class BookPlaybackPreferences internal constructor(private val store: DataStore<Preferences>) {
    private fun speed(id: String) = floatPreferencesKey("book_speed_$id")
    private fun startPart(id: String) = intPreferencesKey("sleep_start_part_$id")
    private fun startOffset(id: String) = longPreferencesKey("sleep_start_offset_$id")
    private fun stopPart(id: String) = intPreferencesKey("sleep_stop_part_$id")
    private fun stopOffset(id: String) = longPreferencesKey("sleep_stop_offset_$id")

    private fun elapsed(id: String) = longPreferencesKey("sleep_elapsed_$id")
    private fun dismissed(id: String) = booleanPreferencesKey("sleep_dismissed_$id")

    suspend fun speedOverride(id: String): Float? = store.data.first()[speed(id)]

    suspend fun setSpeed(id: String, value: Float?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(speed(id)) else prefs[speed(id)] = value
        }
    }

    fun recovery(id: String): Flow<SleepRecovery?> = store.data.map { prefs ->
        val start = SleepPosition(
            prefs[startPart(id)] ?: return@map null,
            prefs[startOffset(id)] ?: return@map null,
        )
        val stop = prefs[stopPart(id)]?.let { part ->
            prefs[stopOffset(id)]?.let { SleepPosition(part, it) }
        }
        SleepRecovery(start, stop, prefs[elapsed(id)], prefs[dismissed(id)] ?: false)
    }.distinctUntilChanged()

    suspend fun saveRecovery(id: String, value: SleepRecovery) {
        store.edit { prefs ->
            prefs.remove(dismissed(id))
            if (value.elapsedMs != null) prefs[elapsed(id)] = value.elapsedMs else prefs.remove(elapsed(id))
            prefs[startPart(id)] = value.start.partIndex
            prefs[startOffset(id)] = value.start.offsetMs
            if (value.stop != null) {
                prefs[stopPart(id)] = value.stop.partIndex
                prefs[stopOffset(id)] = value.stop.offsetMs
            } else {
                prefs.remove(stopPart(id))
                prefs.remove(stopOffset(id))
            }
        }
    }

    suspend fun dismissRecovery(id: String) {
        store.edit { prefs ->
            if (prefs[stopPart(id)] != null) prefs[dismissed(id)] = true
        }
    }

    suspend fun clear(ids: Set<String>) {
        store.edit { prefs ->
            for (id in ids) {
                prefs.remove(speed(id))
                prefs.remove(elapsed(id))
                prefs.remove(dismissed(id))
                prefs.remove(startPart(id))
                prefs.remove(startOffset(id))
                prefs.remove(stopPart(id))
                prefs.remove(stopOffset(id))
            }
        }
    }
}
