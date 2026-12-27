package app.storywire.data.remote

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Legacy singleton shape retained until all callers have moved to
 * [RemoteConnectionConfig]. It is also the decoder input for migration.
 */
data class ConnectionConfig(
    val connectionId: String,
    val address: ServerAddress,
    val username: String,
    val userId: String,
    val libraryId: String? = null,
    val cleartextAcknowledged: Boolean = false,
)

/** Values decoded from the pre-collection preference keys. */
internal data class LegacyConnectionValues(
    val baseUrl: String,
    val connectionId: String,
    val username: String,
    val userId: String,
    val libraryId: String? = null,
    val cleartextAcknowledged: Boolean = false,
)

/** Internal seams used by durable migration instrumentation. */
internal val Context.remoteConnectionDataStore by preferencesDataStore("remote_connection")

internal object RemoteConnectionPreferenceKeys {
    val CONFIGURATION = stringPreferencesKey("remote_configuration")
    val MIGRATION_COMPLETE = booleanPreferencesKey("remote_configuration_migrated_v1")

    // Legacy keys. Do not remove until migrations for existing installs are retired.
    val BASE_URL = stringPreferencesKey("base_url")
    val CONNECTION_ID = stringPreferencesKey("connection_id")
    val USERNAME = stringPreferencesKey("username")
    val USER_ID = stringPreferencesKey("user_id")
    val LIBRARY_ID = stringPreferencesKey("library_id")
    val CLEARTEXT_ACKNOWLEDGED = booleanPreferencesKey("cleartext_acknowledged")
}

/**
 * Persists all non-secret remote connection metadata as one versioned JSON
 * document. The old individual preferences remain readable solely to perform
 * a safe, idempotent migration.
 */
class ConnectionStore(
    private val context: Context,
    private val credentialStore: KeystoreTokenStore = KeystoreTokenStore(context),
) {

    /** Emits the currently stored document. Call [readConfiguration] to trigger legacy migration. */
    val configuration: Flow<RemoteConfiguration> = context.remoteConnectionDataStore.data.map { values ->
        RemoteConfigurationCodec.decodeOrNull(values[RemoteConnectionPreferenceKeys.CONFIGURATION]) ?: RemoteConfiguration()
    }

    /** Compatibility view for the old one-account coordinator. */
    val connection: Flow<ConnectionConfig?> = configuration.map { configuration ->
        configuration.connections.singleOrNull()?.toLegacyConnectionConfig()
    }

    suspend fun readConfiguration(): RemoteConfiguration {
        migrateLegacyIfNeeded()
        return configuration.first()
    }

    suspend fun saveConfiguration(configuration: RemoteConfiguration) {
        val normalized = normalizeForStorage(configuration)
        context.remoteConnectionDataStore.edit { values ->
            values[RemoteConnectionPreferenceKeys.CONFIGURATION] = RemoteConfigurationCodec.encode(normalized)
            values[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] = true
        }
    }

    suspend fun updateConfiguration(transform: (RemoteConfiguration) -> RemoteConfiguration): RemoteConfiguration {
        migrateLegacyIfNeeded()
        var updated: RemoteConfiguration? = null
        context.remoteConnectionDataStore.edit { values ->
            val current = RemoteConfigurationCodec.decodeOrNull(values[RemoteConnectionPreferenceKeys.CONFIGURATION]) ?: RemoteConfiguration()
            updated = normalizeForStorage(transform(current))
            values[RemoteConnectionPreferenceKeys.CONFIGURATION] = RemoteConfigurationCodec.encode(checkNotNull(updated))
            values[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] = true
        }
        return checkNotNull(updated)
    }

    suspend fun upsert(connection: RemoteConnectionConfig): RemoteConfiguration = updateConfiguration { current ->
        val index = current.connections.indexOfFirst { it.connectionId == connection.connectionId }
        val connections = current.connections.toMutableList().apply {
            if (index < 0) add(connection) else set(index, connection)
        }
        current.copy(connections = connections)
    }

    suspend fun remove(connectionId: String): RemoteConfiguration = updateConfiguration { current ->
        val retained = current.connections.filterNot { it.connectionId == connectionId }
        val filter = when (val currentFilter = current.filter) {
            is RemoteBrowseFilter.Connection -> if (currentFilter.connectionId == connectionId) RemoteBrowseFilter.All else currentFilter
            is RemoteBrowseFilter.Library -> if (currentFilter.key.account.connectionId == connectionId) RemoteBrowseFilter.All else currentFilter
            RemoteBrowseFilter.All -> RemoteBrowseFilter.All
        }
        current.copy(connections = retained, filter = filter)
    }

    suspend fun setFilter(filter: RemoteBrowseFilter): RemoteConfiguration =
        updateConfiguration { it.copy(filter = filter) }

    /** Compatibility read that additionally triggers migration. */
    suspend fun read(): ConnectionConfig? = readConfiguration().connections.singleOrNull()?.toLegacyConnectionConfig()

    /** Compatibility write used by the retiring singleton coordinator. */
    suspend fun save(config: ConnectionConfig) {
        val connection = RemoteConnectionConfig(
            connectionId = config.connectionId,
            provider = RemoteProvider.AUDIOBOOKSHELF,
            displayName = config.username,
            address = config.address.baseUrl,
            username = config.username,
            userId = config.userId,
            credentialRef = credentialRef(config.connectionId),
            enabledLibraryIds = config.libraryId?.let(::setOf) ?: emptySet(),
            cleartextAcknowledged = config.cleartextAcknowledged,
        )
        upsert(connection)
    }

    /** Compatibility selection maps to the one persisted enabled-library set. */
    suspend fun setLibraryId(libraryId: String?) {
        updateConfiguration { current ->
            val only = current.connections.singleOrNull() ?: return@updateConfiguration current
            current.copy(connections = listOf(only.copy(enabledLibraryIds = libraryId?.let(::setOf) ?: emptySet())))
        }
    }

    /** Clears all current and legacy metadata, matching the old disconnect contract. */
    suspend fun clear() {
        context.remoteConnectionDataStore.edit { it.clear() }
    }

    private suspend fun migrateLegacyIfNeeded() {
        val snapshot = context.remoteConnectionDataStore.data.first()
        if (snapshot[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] == true) {
            resumeLegacyCredentialRetirement(snapshot)
            return
        }
        val existing = RemoteConfigurationCodec.decodeOrNull(snapshot[RemoteConnectionPreferenceKeys.CONFIGURATION])
        val legacy = snapshot.toLegacyConnectionValues()
        val migrated = migrateLegacy(existing ?: RemoteConfiguration(), legacy)
        // A pre-existing collection is authoritative. Never borrow or retire the
        // singleton token for an unrelated connection if migration is resumed after
        // a newer configuration document was already written.
        val credentialCopied = if (existing?.connections.isNullOrEmpty()) {
            legacy?.let { credentialStore.migrateLegacyCredential(credentialRef(it.connectionId)) } ?: false
        } else {
            false
        }
        var published = false
        context.remoteConnectionDataStore.edit { values ->
            if (values[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] == true) return@edit
            values[RemoteConnectionPreferenceKeys.CONFIGURATION] = RemoteConfigurationCodec.encode(normalizeForStorage(migrated))
            values[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] = true
            published = true
        }
        if (published && credentialCopied) credentialStore.retireLegacyCredential()
    }

    /** Completes the only crash-recoverable post-publication migration step. */
    private suspend fun resumeLegacyCredentialRetirement(snapshot: Preferences) {
        val configuration = RemoteConfigurationCodec.decodeOrNull(snapshot[RemoteConnectionPreferenceKeys.CONFIGURATION]) ?: return
        val legacy = snapshot.toLegacyConnectionValues() ?: return
        val expectedRef = credentialRef(legacy.connectionId)
        val migratedConnection = configuration.connections.singleOrNull { connection ->
            connection.connectionId == legacy.connectionId &&
                connection.provider == RemoteProvider.AUDIOBOOKSHELF &&
                connection.credentialRef == expectedRef
        } ?: return
        credentialStore.retireLegacyCredentialIfCopied(migratedConnection.credentialRef)
    }

    private fun Preferences.toLegacyConnectionValues(): LegacyConnectionValues? {
        val baseUrl = this[RemoteConnectionPreferenceKeys.BASE_URL] ?: return null
        val connectionId = this[RemoteConnectionPreferenceKeys.CONNECTION_ID] ?: return null
        val username = this[RemoteConnectionPreferenceKeys.USERNAME] ?: return null
        val userId = this[RemoteConnectionPreferenceKeys.USER_ID] ?: return null
        return LegacyConnectionValues(
            baseUrl = baseUrl,
            connectionId = connectionId,
            username = username,
            userId = userId,
            libraryId = this[RemoteConnectionPreferenceKeys.LIBRARY_ID],
            cleartextAcknowledged = this[RemoteConnectionPreferenceKeys.CLEARTEXT_ACKNOWLEDGED] ?: false,
        )
    }

    private fun RemoteConnectionConfig.toLegacyConnectionConfig(): ConnectionConfig? = runCatching {
        if (provider != RemoteProvider.AUDIOBOOKSHELF) return@runCatching null
        val legacyUsername = username ?: return@runCatching null
        ConnectionConfig(
            connectionId = connectionId,
            address = ServerAddress.parse(address),
            username = legacyUsername,
            userId = userId,
            libraryId = enabledLibraryIds.singleOrNull(),
            cleartextAcknowledged = cleartextAcknowledged,
        )
    }.getOrNull()

    companion object {
        /** Pure decoder used only while converting existing singleton preference keys. */
        internal fun migrateLegacy(
            existing: RemoteConfiguration,
            legacy: LegacyConnectionValues?,
        ): RemoteConfiguration {
            if (existing.connections.isNotEmpty() || legacy == null) return existing
            val address = ServerAddress.parse(legacy.baseUrl)
            return existing.copy(
                connections = listOf(
                    RemoteConnectionConfig(
                        connectionId = legacy.connectionId,
                        provider = RemoteProvider.AUDIOBOOKSHELF,
                        displayName = legacy.username,
                        address = address.baseUrl,
                        username = legacy.username,
                        userId = legacy.userId,
                        credentialRef = credentialRef(legacy.connectionId),
                        enabledLibraryIds = legacy.libraryId?.let(::setOf) ?: emptySet(),
                        cleartextAcknowledged = legacy.cleartextAcknowledged,
                    ),
                ),
            )
        }

        /** Validation is deliberately owned by the persistence boundary. */
        internal fun validate(configuration: RemoteConfiguration) {
            require(configuration.version == RemoteConfiguration.CURRENT_VERSION) {
                "Unsupported remote configuration version ${configuration.version}"
            }
            require(configuration.connections.map { it.connectionId }.toSet().size == configuration.connections.size) {
                "Remote connection ids must be unique"
            }
            require(configuration.connections.map { it.credentialRef }.toSet().size == configuration.connections.size) {
                "Credential references must be unique"
            }
            configuration.connections.forEach { connection ->
                require(connection.connectionId.isNotBlank()) { "Connection id must not be blank" }
                require(connection.displayName.isNotBlank()) { "Connection display name must not be blank" }
                require(connection.username.isNullOrBlank().not() || connection.provider == RemoteProvider.PLEX) {
                    "Audiobookshelf username must not be blank"
                }
                require(connection.userId.isNotBlank()) { "User id must not be blank" }
                require(connection.credentialRef.isNotBlank()) { "Credential reference must not be blank" }
                require(connection.enabledLibraryIds.none { it.isBlank() }) { "Library id must not be blank" }
                require(connection.provider != RemoteProvider.PLEX || !connection.serverIdentity.isNullOrBlank()) {
                    "Plex server identity must not be blank"
                }
                connection.plexConnections.forEach { endpoint ->
                    require(connection.provider == RemoteProvider.PLEX)
                    require(!ServerAddress.parse(endpoint.uri).isCleartext)
                }
                ServerAddress.parse(connection.address)
                    .requireCleartextAcknowledgement(connection.cleartextAcknowledged)
            }
            when (val filter = configuration.filter) {
                RemoteBrowseFilter.All -> Unit
                is RemoteBrowseFilter.Connection -> require(configuration.connections.any { it.connectionId == filter.connectionId }) {
                    "Browse filter references an unknown connection"
                }
                is RemoteBrowseFilter.Library -> require(configuration.connections.any {
                    it.connectionId == filter.key.account.connectionId && it.userId == filter.key.account.userId
                }) { "Browse filter references an unknown account" }
            }
        }

        private fun normalizeForStorage(configuration: RemoteConfiguration): RemoteConfiguration {
            validate(configuration)
            return configuration.copy(
                connections = configuration.connections.map { connection ->
                    connection.copy(address = ServerAddress.parse(connection.address).baseUrl)
                },
            )
        }

        internal fun credentialRef(connectionId: String): String = "credential:$connectionId"
    }
}
