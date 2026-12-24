package app.storywire.model

/** Durable state for an explicit, complete-book offline transfer. */
enum class OfflineDownloadState {
    QUEUED,
    WAITING_FOR_WIFI,
    DOWNLOADING,
    PAUSED,
    NEEDS_SIGN_IN,
    FAILED,
    VERIFYING,
    DOWNLOADED,
    REMOVING,
}

enum class OfflineNetworkPolicy {
    UNMETERED,
    ANY,
}

data class OfflineDownload(
    val bookId: String,
    val accountConnectionId: String,
    val generation: String,
    val state: OfflineDownloadState,
    val networkPolicy: OfflineNetworkPolicy,
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val completedParts: Int,
    val totalParts: Int,
    val errorCategory: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

data class OfflineDownloadPart(
    val bookId: String,
    val generation: String,
    val sourcePartId: String,
    val order: Int,
    val expectedBytes: Long?,
    val etag: String?,
    val lastModified: String?,
    val relativePath: String,
    val bytesDownloaded: Long,
    val complete: Boolean,
    val sha256: String?,
)

data class OfflineDownloadManifest(
    val bookId: String,
    val generation: String,
    val parts: List<OfflineDownloadPart>,
) {
    init {
        require(bookId.isNotBlank()) { "Download book id must not be blank" }
        require(generation.isNotBlank()) { "Download generation must not be blank" }
        require(parts.map { it.order } == parts.indices.toList()) {
            "Download manifest parts must be ordered and contiguous"
        }
        require(parts.all { it.bookId == bookId && it.generation == generation }) {
            "Download manifest parts must belong to the manifest"
        }
    }

    val isComplete: Boolean
        get() = parts.isNotEmpty() && parts.all { it.complete && it.sha256 != null }
}
