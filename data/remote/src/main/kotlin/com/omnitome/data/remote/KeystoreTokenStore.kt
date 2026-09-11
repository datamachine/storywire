package com.omnitome.data.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** AES-GCM token storage backed by an Android Keystore key and no-backup file. */
class KeystoreTokenStore(context: Context) : TokenStore {
    private val appContext = context.applicationContext
    private val tokenFile = File(appContext.noBackupFilesDir, TOKEN_FILE_NAME)

    override suspend fun read(): TokenPair? = withContext(Dispatchers.IO) {
        if (!tokenFile.isFile) return@withContext null
        try {
            val encrypted = FileInputStream(tokenFile).use { it.readBytes() }
            decode(encrypted)
        } catch (_: Exception) {
            // Fail closed and remove data that cannot be authenticated or parsed.
            runCatching { tokenFile.delete() }
            null
        }
    }

    override suspend fun write(pair: TokenPair) = withContext(Dispatchers.IO) {
        val directory = tokenFile.parentFile ?: error("Token storage directory is unavailable")
        if (!directory.exists()) directory.mkdirs()
        val temporary = File(directory, "$TOKEN_FILE_NAME.tmp")
        val encrypted = encode(pair)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(encrypted)
                output.fd.sync()
            }
            check(temporary.renameTo(tokenFile)) { "Unable to atomically replace token record" }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        tokenFile.delete()
        Unit
    }

    private fun encode(pair: TokenPair): ByteArray {
        val plaintext = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(FILE_VERSION)
                output.writeUTF(pair.accessToken)
                output.writeUTF(pair.refreshToken)
                output.writeBoolean(pair.accessTokenExpiresAtMs != null)
                if (pair.accessTokenExpiresAtMs != null) output.writeLong(pair.accessTokenExpiresAtMs)
            }
            bytes.toByteArray()
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(), SecureRandom())
        val encrypted = cipher.doFinal(plaintext)
        return cipher.iv + encrypted
    }

    private fun decode(bytes: ByteArray): TokenPair {
        require(bytes.size > GCM_NONCE_BYTES) { "Encrypted token record is truncated" }
        val nonce = bytes.copyOfRange(0, GCM_NONCE_BYTES)
        val encrypted = bytes.copyOfRange(GCM_NONCE_BYTES, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, nonce))
        val plaintext = cipher.doFinal(encrypted)
        DataInputStream(ByteArrayInputStream(plaintext)).use { input ->
            require(input.readInt() == FILE_VERSION) { "Unsupported token record" }
            val accessToken = input.readUTF()
            val refreshToken = input.readUTF()
            val expiresAtMs = if (input.readBoolean()) input.readLong() else null
            return TokenPair(accessToken, refreshToken, expiresAtMs)
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "omnitome.remote.tokens.v1"
        const val TOKEN_FILE_NAME = "remote-tokens.bin"
        const val FILE_VERSION = 1
        const val GCM_NONCE_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
