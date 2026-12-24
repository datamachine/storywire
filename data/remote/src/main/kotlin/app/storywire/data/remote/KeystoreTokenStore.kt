package app.storywire.data.remote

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
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AES-GCM credential storage backed by an Android Keystore key and no-backup
 * files. Each credential reference has its own encrypted record, so deleting
 * a connection cannot affect any other provider account.
 *
 * The [TokenStore] methods retain the old singleton token-file contract while
 * legacy installations are migrated. New code should use [RemoteCredentialStore].
 */
class KeystoreTokenStore(context: Context) : TokenStore, RemoteCredentialStore {
    private val appContext = context.applicationContext
    private val tokenFile = File(appContext.noBackupFilesDir, TOKEN_FILE_NAME)

    /** Legacy singleton decoder retained for currently installed app versions. */
    override suspend fun read(): TokenPair? = withContext(Dispatchers.IO) {
        readLegacyToken()
    }

    /** Legacy singleton writer retained for currently installed app versions. */
    override suspend fun write(pair: TokenPair) = withContext(Dispatchers.IO) {
        writeEncrypted(tokenFile, encodeLegacy(pair))
    }

    /** Clears only the retiring singleton token record. */
    override suspend fun clear() = withContext(Dispatchers.IO) {
        tokenFile.delete()
        Unit
    }

    override suspend fun read(ref: String): ProviderCredential? = withContext(Dispatchers.IO) {
        readCredentialFile(credentialFile(ref))
    }

    override suspend fun write(ref: String, credential: ProviderCredential) = withContext(Dispatchers.IO) {
        writeEncrypted(credentialFile(ref), CredentialRecordCodec.encode(credential))
    }

    override suspend fun delete(ref: String) = withContext(Dispatchers.IO) {
        credentialFile(ref).delete()
        Unit
    }

    /** Adapts one keyed Audiobookshelf credential record to the legacy token API. */
    fun tokenStore(ref: String): TokenStore = object : TokenStore {
        override suspend fun read(): TokenPair? = (this@KeystoreTokenStore.read(ref) as? AudiobookshelfCredential)?.tokens

        override suspend fun write(pair: TokenPair) {
            this@KeystoreTokenStore.write(ref, AudiobookshelfCredential(pair))
        }

        override suspend fun clear() {
            this@KeystoreTokenStore.delete(ref)
        }
    }

    /**
     * Copies and decrypts/re-reads the singleton token record before DataStore
     * publishes a migrated connection. It is intentionally explicit: ordinary
     * [read] calls must never borrow a credential from another connection.
     */
    internal suspend fun migrateLegacyCredential(ref: String): Boolean = withContext(Dispatchers.IO) {
        val target = credentialFile(ref)
        val legacy = readLegacyToken()
        val copied = readCredentialFile(target) as? AudiobookshelfCredential
        if (copied != null) {
            if (legacy != null) require(sameTokens(copied.tokens, legacy)) {
                "Migrated credential record does not match the legacy credential"
            }
            return@withContext true
        }
        legacy ?: return@withContext false
        writeEncrypted(target, CredentialRecordCodec.encode(AudiobookshelfCredential(legacy)))
        val verified = readCredentialFile(target) as? AudiobookshelfCredential
            ?: error("Unable to verify migrated credential record")
        check(sameTokens(verified.tokens, legacy)) { "Migrated credential record does not match the legacy credential" }
        true
    }

    /** Retires the singleton record only after configuration publication succeeds. */
    internal suspend fun retireLegacyCredential() = withContext(Dispatchers.IO) {
        tokenFile.delete()
        Unit
    }

    /** Retires a post-publication legacy file only when its keyed copy matches. */
    internal suspend fun retireLegacyCredentialIfCopied(ref: String): Boolean = withContext(Dispatchers.IO) {
        if (!tokenFile.isFile) return@withContext false
        val legacy = readLegacyToken() ?: return@withContext false
        val copied = readCredentialFile(credentialFile(ref)) as? AudiobookshelfCredential ?: return@withContext false
        if (!sameTokens(copied.tokens, legacy)) return@withContext false
        tokenFile.delete()
    }

    private fun readCredentialFile(file: File): ProviderCredential? {
        if (!file.isFile) return null
        return try {
            CredentialRecordCodec.decode(decrypt(FileInputStream(file).use { it.readBytes() }))
        } catch (_: Exception) {
            // A malformed record is isolated to this credential reference.
            runCatching { file.delete() }
            null
        }
    }

    private fun sameTokens(first: TokenPair, second: TokenPair): Boolean =
        first.accessToken == second.accessToken &&
            first.refreshToken == second.refreshToken &&
            first.accessTokenExpiresAtMs == second.accessTokenExpiresAtMs

    private fun readLegacyToken(): TokenPair? {
        if (!tokenFile.isFile) return null
        return try {
            decodeLegacy(decrypt(FileInputStream(tokenFile).use { it.readBytes() }))
        } catch (_: Exception) {
            // Fail closed and remove data that cannot be authenticated or parsed.
            runCatching { tokenFile.delete() }
            null
        }
    }

    private fun writeEncrypted(target: File, plaintext: ByteArray) {
        val directory = target.parentFile ?: error("Token storage directory is unavailable")
        if (!directory.exists()) check(directory.mkdirs() || directory.exists()) { "Unable to create token storage directory" }
        val temporary = File(directory, "${target.name}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(encrypt(plaintext))
                output.fd.sync()
            }
            check(temporary.renameTo(target)) { "Unable to atomically replace token record" }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(), SecureRandom())
        return cipher.iv + cipher.doFinal(plaintext)
    }

    private fun decrypt(bytes: ByteArray): ByteArray {
        require(bytes.size > GCM_NONCE_BYTES) { "Encrypted token record is truncated" }
        val nonce = bytes.copyOfRange(0, GCM_NONCE_BYTES)
        val encrypted = bytes.copyOfRange(GCM_NONCE_BYTES, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, nonce))
        return cipher.doFinal(encrypted)
    }

    private fun encodeLegacy(pair: TokenPair): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(LEGACY_FILE_VERSION)
            output.writeUTF(pair.accessToken)
            output.writeUTF(pair.refreshToken)
            output.writeBoolean(pair.accessTokenExpiresAtMs != null)
            if (pair.accessTokenExpiresAtMs != null) output.writeLong(pair.accessTokenExpiresAtMs)
        }
        bytes.toByteArray()
    }

    private fun decodeLegacy(bytes: ByteArray): TokenPair = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == LEGACY_FILE_VERSION) { "Unsupported token record" }
        val accessToken = input.readUTF()
        val refreshToken = input.readUTF()
        val expiresAtMs = if (input.readBoolean()) input.readLong() else null
        require(input.available() == 0) { "Trailing legacy token data" }
        TokenPair(accessToken, refreshToken, expiresAtMs)
    }

    private fun credentialFile(ref: String): File {
        require(ref.isNotBlank()) { "Credential reference must not be blank" }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(ref.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(appContext.noBackupFilesDir, "remote-credential-$hash.bin")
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
        const val KEY_ALIAS = "storywire.remote.tokens.v1"
        const val TOKEN_FILE_NAME = "remote-tokens.bin"
        const val LEGACY_FILE_VERSION = 1
        const val GCM_NONCE_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/** Plaintext schema before it is encrypted by [KeystoreTokenStore]. */
internal object CredentialRecordCodec {
    private const val VERSION = 1
    private const val AUDIOBOOKSHELF = 1
    private const val PLEX = 2

    fun encode(credential: ProviderCredential): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(VERSION)
            when (credential) {
                is AudiobookshelfCredential -> {
                    output.writeByte(AUDIOBOOKSHELF)
                    output.writeUTF(credential.tokens.accessToken)
                    output.writeUTF(credential.tokens.refreshToken)
                    output.writeBoolean(credential.tokens.accessTokenExpiresAtMs != null)
                    if (credential.tokens.accessTokenExpiresAtMs != null) output.writeLong(credential.tokens.accessTokenExpiresAtMs)
                }
                is PlexAccessTokenCredential -> {
                    output.writeByte(PLEX)
                    output.writeUTF(credential.accessToken)
                }
            }
        }
        bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): ProviderCredential = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == VERSION) { "Unsupported credential record" }
        val credential = when (input.readUnsignedByte()) {
            AUDIOBOOKSHELF -> {
                val accessToken = input.readUTF()
                val refreshToken = input.readUTF()
                val expiresAtMs = if (input.readBoolean()) input.readLong() else null
                AudiobookshelfCredential(TokenPair(accessToken, refreshToken, expiresAtMs))
            }
            PLEX -> PlexAccessTokenCredential(input.readUTF())
            else -> throw IllegalArgumentException("Unsupported credential provider")
        }
        require(input.available() == 0) { "Trailing credential data" }
        credential
    }

    fun decodeOrNull(bytes: ByteArray): ProviderCredential? = runCatching { decode(bytes) }.getOrNull()
}
