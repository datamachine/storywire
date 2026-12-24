package app.storywire.data.remote

import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.model.source.RemoteProvider
import java.io.File
import java.security.KeyStore as JavaKeyStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectionStoreMigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var credentials: KeystoreTokenStore
    private lateinit var store: ConnectionStore
    private val legacyTokenFile: File
        get() = File(context.noBackupFilesDir, "remote-tokens.bin")

    @Before
    fun setUp() = runBlocking {
        clearState()
        credentials = KeystoreTokenStore(context)
        store = ConnectionStore(context, credentials)
    }

    @After
    fun tearDown() = runBlocking {
        clearState()
    }

    @Test
    fun migratesRealLegacyPreferencesAndTokenIntoOneAtomicConfigurationDocument() = runBlocking {
        seedLegacyPreferences(connectionId = "legacy-connection", libraryId = "library-1")
        credentials.write(TokenPair("legacy-access", "legacy-refresh", 1234L))

        val migrated = store.readConfiguration()
        val connection = migrated.connections.single()
        val values = context.remoteConnectionDataStore.data.first()
        val persisted = RemoteConfigurationCodec.decode(values[RemoteConnectionPreferenceKeys.CONFIGURATION]!!)

        assertEquals(RemoteProvider.AUDIOBOOKSHELF, connection.provider)
        assertEquals("legacy-connection", connection.connectionId)
        assertEquals("https://books.example/abs/", connection.address)
        assertEquals("reader", connection.username)
        assertEquals("user-1", connection.userId)
        assertEquals(setOf("library-1"), connection.enabledLibraryIds)
        assertEquals("credential:legacy-connection", connection.credentialRef)
        assertEquals(migrated, persisted)
        assertTrue(values[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] == true)
        assertNull(credentials.read())
        val copied = credentials.read(connection.credentialRef) as AudiobookshelfCredential
        assertEquals("legacy-access", copied.tokens.accessToken)
        assertEquals("legacy-refresh", copied.tokens.refreshToken)

        val restarted = ConnectionStore(context, KeystoreTokenStore(context)).readConfiguration()
        assertEquals(migrated, restarted)
        assertEquals(1, restarted.connections.size)
    }

    @Test
    fun missingOrCorruptLegacyCredentialRetainsConfigurationAndNeedsSignIn() = runBlocking {
        seedLegacyPreferences(connectionId = "missing-credential", libraryId = null)

        val missing = store.readConfiguration().connections.single()
        assertEquals(CredentialAvailability.NEEDS_SIGN_IN, missing.credentialAvailability(credentials.read(missing.credentialRef)))
        assertTrue(context.remoteConnectionDataStore.data.first()[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] == true)

        clearState()
        credentials = KeystoreTokenStore(context)
        store = ConnectionStore(context, credentials)
        seedLegacyPreferences(connectionId = "corrupt-credential", libraryId = null)
        credentials.write(TokenPair("access", "refresh"))
        legacyTokenFile.writeBytes(byteArrayOf(1, 2, 3))

        val corrupt = store.readConfiguration().connections.single()
        assertEquals(CredentialAvailability.NEEDS_SIGN_IN, corrupt.credentialAvailability(credentials.read(corrupt.credentialRef)))
        assertTrue(context.remoteConnectionDataStore.data.first()[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] == true)
        assertFalse(legacyTokenFile.exists())
    }

    @Test
    fun markerRestartRetiresOnlyTheVerifiedCopiedLegacyCredential() = runBlocking {
        seedLegacyPreferences(connectionId = "legacy", libraryId = null)
        val legacy = TokenPair("access", "refresh")
        credentials.write(legacy)
        val configuration = ConnectionStore.migrateLegacy(
            RemoteConfiguration(),
            LegacyConnectionValues("https://books.example", "legacy", "reader", "user-1"),
        )
        val migratedRef = configuration.connections.single().credentialRef
        credentials.migrateLegacyCredential(migratedRef)
        publishMarkerAndConfiguration(configuration)

        // Simulate process death after DataStore publication but before legacy-file retirement.
        assertNotNull(credentials.read())
        val restarted = ConnectionStore(context, KeystoreTokenStore(context))
        assertEquals(configuration, restarted.readConfiguration())
        assertNull(credentials.read())
        assertTrue(credentials.read(migratedRef) is AudiobookshelfCredential)
    }

    @Test
    fun markerRestartCannotBorrowLegacyCredentialForAnotherReference() = runBlocking {
        seedLegacyPreferences(connectionId = "legacy", libraryId = null)
        val legacy = TokenPair("access", "refresh")
        credentials.write(legacy)
        val configuration = ConnectionStore.migrateLegacy(
            RemoteConfiguration(),
            LegacyConnectionValues("https://books.example", "legacy", "reader", "user-1"),
        )
        val migratedRef = configuration.connections.single().credentialRef
        credentials.write("credential:other", AudiobookshelfCredential(legacy))
        val unrelated = RemoteConnectionConfig(
            connectionId = "other",
            provider = RemoteProvider.AUDIOBOOKSHELF,
            displayName = "Other server",
            address = "https://other.example",
            username = "reader",
            userId = "other-user",
            credentialRef = "credential:other",
        )
        publishMarkerAndConfiguration(configuration.copy(connections = listOf(unrelated) + configuration.connections))

        assertEquals(
            listOf("other", "legacy"),
            ConnectionStore(context, KeystoreTokenStore(context)).readConfiguration().connections.map { it.connectionId },
        )
        assertNotNull(credentials.read())
        assertNull(credentials.read(migratedRef))
        assertTrue(credentials.read("credential:other") is AudiobookshelfCredential)
    }

    @Test
    fun upsertPersistsAnEditWithoutChangingItsConnectionId() = runBlocking {
        val original = RemoteConnectionConfig(
            connectionId = "stable-id",
            provider = RemoteProvider.AUDIOBOOKSHELF,
            displayName = "Initial name",
            address = "https://books.example/abs",
            username = "reader",
            userId = "user-1",
            credentialRef = "credential:stable-id",
            enabledLibraryIds = setOf("fiction"),
        )
        store.saveConfiguration(RemoteConfiguration(connections = listOf(original)))

        store.upsert(original.copy(displayName = "Edited name", enabledLibraryIds = setOf("fiction", "history")))
        val reloaded = ConnectionStore(context, KeystoreTokenStore(context)).readConfiguration().connections.single()

        assertEquals("stable-id", reloaded.connectionId)
        assertEquals("Edited name", reloaded.displayName)
        assertEquals(setOf("fiction", "history"), reloaded.enabledLibraryIds)
    }

    private suspend fun seedLegacyPreferences(connectionId: String, libraryId: String?) {
        context.remoteConnectionDataStore.edit { values ->
            values[RemoteConnectionPreferenceKeys.BASE_URL] = "https://books.example/abs"
            values[RemoteConnectionPreferenceKeys.CONNECTION_ID] = connectionId
            values[RemoteConnectionPreferenceKeys.USERNAME] = "reader"
            values[RemoteConnectionPreferenceKeys.USER_ID] = "user-1"
            if (libraryId == null) values.remove(RemoteConnectionPreferenceKeys.LIBRARY_ID)
            else values[RemoteConnectionPreferenceKeys.LIBRARY_ID] = libraryId
            values[RemoteConnectionPreferenceKeys.CLEARTEXT_ACKNOWLEDGED] = false
        }
    }

    private suspend fun publishMarkerAndConfiguration(configuration: RemoteConfiguration) {
        context.remoteConnectionDataStore.edit { values ->
            values[RemoteConnectionPreferenceKeys.CONFIGURATION] = RemoteConfigurationCodec.encode(configuration)
            values[RemoteConnectionPreferenceKeys.MIGRATION_COMPLETE] = true
        }
    }

    private suspend fun clearState() {
        context.remoteConnectionDataStore.edit { it.clear() }
        context.noBackupFilesDir.listFiles()
            ?.filter { it.name == "remote-tokens.bin" || it.name.startsWith("remote-credential-") }
            ?.forEach { it.delete() }
        JavaKeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            if (containsAlias("storywire.remote.tokens.v1")) deleteEntry("storywire.remote.tokens.v1")
        }
    }
}
