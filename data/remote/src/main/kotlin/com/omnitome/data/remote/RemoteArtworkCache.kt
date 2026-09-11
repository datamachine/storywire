package com.omnitome.data.remote

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Downloads authenticated covers into private, token-free app storage. */
class RemoteArtworkCache(
    context: Context,
    private val coordinator: TokenCoordinator,
    private val account: SourceAccount,
) {
    private val appContext = context.applicationContext
    // Keep remote artwork below the provider's existing private covers root. The URI is still
    // token-free and cannot escape this app's FileProvider paths configuration.
    private val directory = File(appContext.filesDir, "covers/remote/${account.connectionId}")

    suspend fun cover(ref: SourceBookRef): Uri? = withContext(Dispatchers.IO) {
        require(ref.account == account) { "Source account does not match the active connection" }
        directory.mkdirs()
        val target = File(directory, "${digest(ref.itemId)}.img")
        if (target.isFile && target.length() in 1..MAX_COVER_BYTES) return@withContext providerUri(target)

        val response = coordinator.authorizedRequest(RemoteRequest.get("items", ref.itemId, "cover"))
        if (response.statusCode == 404) return@withContext null
        if (response.statusCode !in 200..299) throw RemoteHttpException(response.statusCode, "cover")
        val contentType = response.headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
        if (contentType != null && !contentType.startsWith("image/")) return@withContext null
        val bytes = response.bodyBytes ?: return@withContext null
        if (bytes.isEmpty() || bytes.size > MAX_COVER_BYTES) {
            throw RemoteProtocolException("Audiobookshelf cover was too large or empty")
        }

        val temporary = File.createTempFile("cover-", ".tmp", directory)
        try {
            temporary.outputStream().use { it.write(bytes) }
            check(temporary.renameTo(target)) { "Could not commit Audiobookshelf cover cache" }
            providerUri(target)
        } finally {
            temporary.delete()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        directory.deleteRecursively()
    }

    private fun providerUri(file: File): Uri = FileProvider.getUriForFile(
        appContext,
        "${appContext.packageName}.fileprovider",
        file,
    )

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_COVER_BYTES = 5 * 1024 * 1024L
    }
}
