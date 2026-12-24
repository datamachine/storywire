package app.storywire.data.remote

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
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
        // Include the library coordinate so identical provider item IDs in two libraries
        // cannot return one another's artwork.
        val target = File(directory, "${digest(ref.libraryId, ref.itemId)}.img")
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

    suspend fun clear() = clearExcept(emptySet())

    suspend fun clearExcept(preservedRefs: Set<SourceBookRef>) = withContext(Dispatchers.IO) {
        val retained = preservedRefs
            .asSequence()
            .filter { it.account == account }
            .flatMap { ref ->
                // Retain the pre-library-key filename too, so already imported offline books
                // do not lose their cover when upgrading from the first remote cache format.
                sequenceOf(digest(ref.libraryId, ref.itemId), digest(ref.itemId))
            }
            .map { "$it.img" }
            .toSet()
        if (retained.isEmpty()) {
            directory.deleteRecursively()
            return@withContext
        }
        directory.listFiles()?.forEach { file ->
            if (file.name !in retained) file.deleteRecursively()
        }
    }

    private fun providerUri(file: File): Uri = FileProvider.getUriForFile(
        appContext,
        "${appContext.packageName}.fileprovider",
        file,
    )

    private fun digest(vararg values: String): String = MessageDigest.getInstance("SHA-256")
        .digest(values.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_COVER_BYTES = 5 * 1024 * 1024L
    }
}
