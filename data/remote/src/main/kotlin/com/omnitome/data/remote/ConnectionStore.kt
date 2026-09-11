package com.omnitome.data.remote

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class ConnectionConfig(
    val connectionId: String,
    val address: ServerAddress,
    val username: String,
    val userId: String,
    val libraryId: String? = null,
    val cleartextAcknowledged: Boolean = false,
)

private val Context.remoteConnectionDataStore by preferencesDataStore("remote_connection")

/** Persists endpoint/account metadata only; tokens live in [TokenStore]. */
class ConnectionStore(private val context: Context) {
    private object Keys {
        val BASE_URL = stringPreferencesKey("base_url")
        val CONNECTION_ID = stringPreferencesKey("connection_id")
        val USERNAME = stringPreferencesKey("username")
        val USER_ID = stringPreferencesKey("user_id")
        val LIBRARY_ID = stringPreferencesKey("library_id")
        val CLEARTEXT_ACKNOWLEDGED = booleanPreferencesKey("cleartext_acknowledged")
    }

    val connection: Flow<ConnectionConfig?> = context.remoteConnectionDataStore.data.map { values ->
        values.toConnectionConfig()
    }

    suspend fun read(): ConnectionConfig? = connection.first()

    suspend fun save(config: ConnectionConfig) {
        require(config.username.isNotBlank()) { "Username must not be blank" }
        require(config.userId.isNotBlank()) { "User id must not be blank" }
        require(config.connectionId.isNotBlank()) { "Connection id must not be blank" }
        config.address.requireCleartextAcknowledgement(config.cleartextAcknowledged)
        context.remoteConnectionDataStore.edit { values ->
            values[Keys.BASE_URL] = config.address.baseUrl
            values[Keys.CONNECTION_ID] = config.connectionId
            values[Keys.USERNAME] = config.username
            values[Keys.USER_ID] = config.userId
            if (config.libraryId == null) values.remove(Keys.LIBRARY_ID) else values[Keys.LIBRARY_ID] = config.libraryId
            values[Keys.CLEARTEXT_ACKNOWLEDGED] = config.cleartextAcknowledged
        }
    }

    suspend fun setLibraryId(libraryId: String?) {
        context.remoteConnectionDataStore.edit { values ->
            if (libraryId == null) values.remove(Keys.LIBRARY_ID) else values[Keys.LIBRARY_ID] = libraryId
        }
    }

    suspend fun clear() {
        context.remoteConnectionDataStore.edit { it.clear() }
    }

    private fun Preferences.toConnectionConfig(): ConnectionConfig? {
        val baseUrl = this[Keys.BASE_URL] ?: return null
        val connectionId = this[Keys.CONNECTION_ID] ?: return null
        val username = this[Keys.USERNAME] ?: return null
        val userId = this[Keys.USER_ID] ?: return null
        val address = runCatching { ServerAddress.parse(baseUrl) }.getOrNull() ?: return null
        return ConnectionConfig(
            connectionId = connectionId,
            address = address,
            username = username,
            userId = userId,
            libraryId = this[Keys.LIBRARY_ID],
            cleartextAcknowledged = this[Keys.CLEARTEXT_ACKNOWLEDGED] ?: false,
        )
    }
}
