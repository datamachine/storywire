package app.storywire.data.remote

import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionStoreMigrationTest {
    @Test
    fun `configuration round trips multiple connections with identical library ids`() {
        val first = config(connectionId = "connection-a", userId = "reader-a", libraryIds = setOf("library-1"))
        val second = config(connectionId = "connection-b", userId = "reader-b", libraryIds = setOf("library-1", "library-2"))
        val original = RemoteConfiguration(
            connections = listOf(first, second),
            filter = RemoteBrowseFilter.Library(RemoteLibraryKey(SourceAccount("connection-b", "reader-b"), "library-1")),
        )

        assertEquals(original, RemoteConfigurationCodec.decode(RemoteConfigurationCodec.encode(original)))
    }

    @Test
    fun `all browse filter variants round trip`() {
        val connection = config()
        val filters = listOf(
            RemoteBrowseFilter.All,
            RemoteBrowseFilter.Connection(connection.connectionId),
            RemoteBrowseFilter.Library(RemoteLibraryKey(SourceAccount(connection.connectionId, connection.userId), "library-1")),
        )

        filters.forEach { filter ->
            val configuration = RemoteConfiguration(connections = listOf(connection), filter = filter)
            assertEquals(filter, RemoteConfigurationCodec.decode(RemoteConfigurationCodec.encode(configuration)).filter)
        }
    }

    @Test
    fun `store validation preserves enabled library sets and rejects invalid endpoints`() {
        val configuration = RemoteConfiguration(connections = listOf(config(libraryIds = setOf("fiction", "history"))))

        ConnectionStore.validate(configuration)
        assertEquals(setOf("fiction", "history"), configuration.connections.single().enabledLibraryIds)
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionStore.validate(RemoteConfiguration(connections = listOf(config(address = "https://books.example/?token=secret"))))
        }
    }

    @Test
    fun `store validation rejects duplicate remote library keys`() {
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionStore.validate(
                RemoteConfiguration(
                    connections = listOf(
                        config(connectionId = "connection-a", userId = "reader", libraryIds = setOf("library-1")),
                        config(connectionId = "connection-a", userId = "reader", libraryIds = setOf("library-1")),
                    ),
                ),
            )
        }
    }

    @Test
    fun `store validation requires unique credential references`() {
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionStore.validate(
                RemoteConfiguration(
                    connections = listOf(
                        config(connectionId = "connection-a"),
                        config(connectionId = "connection-b").copy(credentialRef = "credential:connection-a"),
                    ),
                ),
            )
        }
    }

    @Test
    fun `plex requires a machine identity while allowing no display username`() {
        val plex = config(connectionId = "plex").copy(
            provider = RemoteProvider.PLEX,
            username = null,
            serverIdentity = "machine-1",
        )

        ConnectionStore.validate(RemoteConfiguration(connections = listOf(plex)))
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionStore.validate(RemoteConfiguration(connections = listOf(plex.copy(serverIdentity = null))))
        }
    }

    @Test
    fun `legacy values migrate once into an audiobookshelf connection`() {
        val legacy = LegacyConnectionValues(
            baseUrl = "https://books.example/abs",
            connectionId = "legacy-connection",
            username = "reader",
            userId = "user-1",
            libraryId = "library-1",
            cleartextAcknowledged = false,
        )

        val migrated = ConnectionStore.migrateLegacy(RemoteConfiguration(), legacy)
        val connection = migrated.connections.single()

        assertEquals(RemoteProvider.AUDIOBOOKSHELF, connection.provider)
        assertEquals("legacy-connection", connection.connectionId)
        assertEquals("https://books.example/abs/", connection.address)
        assertEquals("reader", connection.username)
        assertEquals("user-1", connection.userId)
        assertEquals(setOf("library-1"), connection.enabledLibraryIds)
        assertEquals("credential:legacy-connection", connection.credentialRef)
    }

    @Test
    fun `migration retry keeps its previously migrated configuration`() {
        val legacy = LegacyConnectionValues(
            baseUrl = "https://books.example",
            connectionId = "legacy-connection",
            username = "reader",
            userId = "user-1",
        )
        val migrated = ConnectionStore.migrateLegacy(RemoteConfiguration(), legacy)

        assertEquals(migrated, ConnectionStore.migrateLegacy(migrated, legacy))
    }

    @Test
    fun `an existing multi-source document is authoritative during legacy retry`() {
        val existing = RemoteConfiguration(connections = listOf(config("new-connection")))
        val legacy = LegacyConnectionValues(
            baseUrl = "https://old.example",
            connectionId = "legacy-connection",
            username = "reader",
            userId = "old-user",
        )

        assertEquals(existing, ConnectionStore.migrateLegacy(existing, legacy))
    }

    @Test
    fun `missing credentials retain configuration and report needs sign in`() {
        val migrated = ConnectionStore.migrateLegacy(
            RemoteConfiguration(),
            LegacyConnectionValues("https://books.example", "legacy", "reader", "user-1"),
        )

        assertFalse(migrated.connections.isEmpty())
        assertEquals(CredentialAvailability.NEEDS_SIGN_IN, migrated.connections.single().credentialAvailability(null))
        assertTrue(migrated.connections.single().credentialAvailability(AudiobookshelfCredential(TokenPair("access", "refresh"))) == CredentialAvailability.READY)
    }

    @Test
    fun `progress sync defaults off when decoding older configuration json`() {
        val legacyJson = """
            {
              "version": 1,
              "connections": [
                {
                  "connectionId": "legacy",
                  "provider": "AUDIOBOOKSHELF",
                  "displayName": "Books",
                  "address": "https://books.example/abs/",
                  "username": "reader",
                  "userId": "user-1",
                  "credentialRef": "credential:legacy",
                  "enabledLibraryIds": ["library-1"],
                  "cleartextAcknowledged": false
                }
              ],
              "filter": { "type": "all" }
            }
        """.trimIndent()

        val decoded = RemoteConfigurationCodec.decode(legacyJson)

        assertFalse(decoded.connections.single().syncProgress)
    }

    @Test
    fun `progress sync opt in round trips through stored configuration`() {
        val config = config().copy(syncProgress = true)
        val configuration = RemoteConfiguration(connections = listOf(config))

        val decoded = RemoteConfigurationCodec.decode(RemoteConfigurationCodec.encode(configuration))

        assertTrue(decoded.connections.single().syncProgress)
        assertEquals(configuration, decoded)
    }

    @Test
    fun `provider-mismatched credentials need sign in while refreshable access tokens remain usable`() {
        val audiobookshelf = config("abs")
        val plex = config("plex").copy(
            provider = RemoteProvider.PLEX,
            username = null,
            serverIdentity = "machine-plex",
        )

        assertEquals(
            CredentialAvailability.READY,
            audiobookshelf.credentialAvailability(
                AudiobookshelfCredential(TokenPair("access", "refresh", System.currentTimeMillis() - 1L)),
            ),
        )
        assertEquals(
            CredentialAvailability.NEEDS_SIGN_IN,
            audiobookshelf.credentialAvailability(PlexAccessTokenCredential("plex-token")),
        )
        assertEquals(
            CredentialAvailability.NEEDS_SIGN_IN,
            plex.credentialAvailability(AudiobookshelfCredential(TokenPair("access", "refresh"))),
        )
        assertEquals(
            CredentialAvailability.READY,
            plex.credentialAvailability(PlexAccessTokenCredential("plex-token")),
        )
    }

    private fun config(
        connectionId: String = "connection-a",
        userId: String = "reader-a",
        address: String = "https://books.example/abs/",
        libraryIds: Set<String> = emptySet(),
    ) = RemoteConnectionConfig(
        connectionId = connectionId,
        provider = RemoteProvider.AUDIOBOOKSHELF,
        displayName = "Books",
        address = address,
        username = "reader",
        userId = userId,
        serverIdentity = null,
        credentialRef = "credential:$connectionId",
        enabledLibraryIds = libraryIds,
        cleartextAcknowledged = false,
    )
}
