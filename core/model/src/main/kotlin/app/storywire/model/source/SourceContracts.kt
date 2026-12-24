package app.storywire.model.source

import app.storywire.model.Book
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** Stable identity for one configured server account; contains no endpoint or token. */
@Serializable
data class SourceAccount(
    val connectionId: String,
    val userId: String,
) {
    init {
        require(connectionId.isNotBlank()) { "Source connection id must not be blank" }
        require(userId.isNotBlank()) { "Source user id must not be blank" }
    }
}

data class SourceBookRef(
    val account: SourceAccount,
    val libraryId: String,
    val itemId: String,
) {
    init {
        require(libraryId.isNotBlank()) { "Source library id must not be blank" }
        require(itemId.isNotBlank()) { "Source item id must not be blank" }
    }
}

/** Stable identity for one remotely discovered library. */
@Serializable
data class RemoteLibraryKey(
    val account: SourceAccount,
    val libraryId: String,
) {
    init {
        require(libraryId.isNotBlank()) { "Source library id must not be blank" }
    }
}

data class SourcePartRef(
    val book: SourceBookRef,
    val audioFileId: String,
) {
    init {
        require(audioFileId.isNotBlank()) { "Source audio file id must not be blank" }
    }
}

data class SourceLibrary(
    val id: String,
    val name: String,
)

data class SourceBookSummary(
    val ref: SourceBookRef,
    val title: String,
    val author: String?,
    val seriesName: String? = null,
    val seriesPosition: Double? = null,
    val tags: List<String> = emptyList(),
    val sourceAddedAtSeconds: Long? = null,
    val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    val narrators: List<String> = emptyList(),
    val collections: List<String> = emptyList(),
    val durationMs: Long? = null,
    val releaseYear: Int? = null,
)

data class SourcePage(
    val items: List<SourceBookSummary>,
    val nextPage: Int?,
)

interface BookSource {
    suspend fun libraries(): List<SourceLibrary>
    suspend fun books(libraryId: String, page: Int): SourcePage
    suspend fun book(ref: SourceBookRef): Book
}

/** Collision-resistant local keys derived only from source coordinates. */
object SourceIdentity {
    fun bookId(ref: SourceBookRef): String = "source:${digest(ref.account.connectionId, ref.account.userId, ref.libraryId, ref.itemId)}"

    fun partId(ref: SourcePartRef): String = "${bookId(ref.book)}:part:${digest(ref.audioFileId)}"

    private fun digest(vararg values: String): String {
        val input = values.joinToString("\u0000")
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
