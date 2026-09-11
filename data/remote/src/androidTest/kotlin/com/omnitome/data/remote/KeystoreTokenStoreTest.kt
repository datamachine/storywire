package com.omnitome.data.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore as JavaKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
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
        deleteKey()
    }

    @After
    fun tearDown() = runBlocking {
        store.clear()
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

    private fun deleteKey() {
        JavaKeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            if (containsAlias("omnitome.remote.tokens.v1")) deleteEntry("omnitome.remote.tokens.v1")
        }
    }
}
