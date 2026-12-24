package app.storywire.data.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore as JavaKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreTokenStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var store: KeystoreTokenStore
    private val tokenFile: File
        get() = File(context.noBackupFilesDir, "remote-tokens.bin")

    @Before
    fun setUp() = runBlocking {
        store = KeystoreTokenStore(context)
        store.clear()
        clearCredentialRecords()
        deleteKey()
    }

    @After
    fun tearDown() = runBlocking {
        store.clear()
        clearCredentialRecords()
        deleteKey()
    }

    @Test
    fun roundTripUsesPrivateEncryptedFile() = runBlocking {
        val pair = TokenPair("access-value", "refresh-value", 1234L)

        store.write(pair)
        val restored = store.read()

        assertTrue(tokenFile.isFile)
        assertFalse(tokenFile.readBytes().toString(Charsets.UTF_8).contains("access-value"))
        assertFalse(tokenFile.readBytes().toString(Charsets.UTF_8).contains("refresh-value"))
        assertNotEquals(null, restored)
        assertTrue(restored!!.accessToken == pair.accessToken)
        assertTrue(restored.refreshToken == pair.refreshToken)
        assertTrue(restored.accessTokenExpiresAtMs == pair.accessTokenExpiresAtMs)
    }

    @Test
    fun eachWriteReplacesCiphertextWithFreshNonce() = runBlocking {
        store.write(TokenPair("access-one", "refresh-one"))
        val first = tokenFile.readBytes()

        store.write(TokenPair("access-two", "refresh-two"))
        val second = tokenFile.readBytes()

        assertNotEquals(first.toList(), second.toList())
        assertTrue(store.read()!!.accessToken == "access-two")
    }

    @Test
    fun corruptionFailsClosedAndKeyDeletionDoesNotExposeTokens() = runBlocking {
        store.write(TokenPair("access-value", "refresh-value"))
        val bytes = tokenFile.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        tokenFile.writeBytes(bytes)
        assertNull(store.read())

        store.write(TokenPair("access-value", "refresh-value"))
        deleteKey()
        assertNull(store.read())
    }

    @Test
    fun legacyCredentialCopyIsVerifiedAndCanBeRetiredAfterConfigurationPublication() = runBlocking {
        val legacy = TokenPair("access-value", "refresh-value", 1234L)
        store.write(legacy)

        assertTrue(store.migrateLegacyCredential("credential:legacy-connection"))
        val copied = store.read("credential:legacy-connection") as AudiobookshelfCredential
        assertTrue(copied.tokens.accessToken == legacy.accessToken)
        assertTrue(copied.tokens.refreshToken == legacy.refreshToken)

        // This is the restart-safe post-publication step: it retires only a
        // legacy file whose keyed record is present and byte-for-byte equivalent.
        assertTrue(store.retireLegacyCredentialIfCopied("credential:legacy-connection"))
        assertNull(store.read())
        assertTrue(store.read("credential:legacy-connection") is AudiobookshelfCredential)
        store.delete("credential:legacy-connection")
    }

    @Test
    fun credentialReferencesAreEncryptedAndDeletingOneLeavesTheOtherReadable() = runBlocking {
        val absRef = "credential:abs"
        val plexRef = "credential:plex"
        store.write(absRef, AudiobookshelfCredential(TokenPair("abs-access-secret", "abs-refresh-secret", 1234L)))
        store.write(plexRef, PlexAccessTokenCredential("plex-access-secret"))

        val ciphertext = context.noBackupFilesDir.listFiles()
            ?.filter { it.name.startsWith("remote-credential-") }
            ?.joinToString(separator = "") { it.readBytes().toString(Charsets.UTF_8) }
            .orEmpty()
        assertFalse(ciphertext.contains("abs-access-secret"))
        assertFalse(ciphertext.contains("abs-refresh-secret"))
        assertFalse(ciphertext.contains("plex-access-secret"))

        val abs = store.read(absRef) as AudiobookshelfCredential
        val plex = store.read(plexRef) as PlexAccessTokenCredential
        assertEquals("abs-access-secret", abs.tokens.accessToken)
        assertEquals("plex-access-secret", plex.accessToken)

        store.delete(absRef)
        assertNull(store.read(absRef))
        assertEquals("plex-access-secret", (store.read(plexRef) as PlexAccessTokenCredential).accessToken)
    }

    private fun clearCredentialRecords() {
        context.noBackupFilesDir.listFiles()
            ?.filter { it.name.startsWith("remote-credential-") }
            ?.forEach { it.delete() }
    }

    private fun deleteKey() {
        JavaKeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            if (containsAlias("storywire.remote.tokens.v1")) deleteEntry("storywire.remote.tokens.v1")
        }
    }
}
