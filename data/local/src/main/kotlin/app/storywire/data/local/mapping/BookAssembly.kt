package app.storywire.data.local.mapping

import app.storywire.model.BookMath

/** Book-level facts derived purely from ordered part seeds (no resources/URIs). */
data class AssembledBook(
    val title: String,
    val author: String?,
    val orderedParts: List<PartSeed>,
    val totalDurationMs: Long,
)

/**
 * Derives book-level title/author and total duration from per-file seeds.
 * Pure and JVM-testable; [BookFactory] attaches resources on top of this.
 */
object BookAssembly {

    fun assemble(seeds: List<PartSeed>, containerName: String?): AssembledBook {
        val ordered = PartOrdering.order(seeds)
        return AssembledBook(
            title = deriveTitle(ordered, containerName),
            author = deriveAuthor(ordered),
            orderedParts = ordered,
            totalDurationMs = BookMath.totalDuration(ordered.map { it.durationMs }),
        )
    }

    fun deriveTitle(ordered: List<PartSeed>, containerName: String?): String {
        if (ordered.isEmpty()) return containerName?.takeIf { it.isNotBlank() } ?: "Untitled"
        val single = ordered.singleOrNull()
        if (single != null) {
            return single.album?.takeIf { it.isNotBlank() }
                ?: single.title?.takeIf { it.isNotBlank() }
                ?: single.displayName.trim()
        }
        val commonAlbum = ordered.mapNotNull { it.album }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().singleOrNull()
        return commonAlbum
            ?: containerName?.takeIf { it.isNotBlank() }
            ?: ordered.first().displayName.trim()
    }

    fun deriveAuthor(ordered: List<PartSeed>): String? {
        val authors = ordered.mapNotNull { it.artist }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return authors.singleOrNull()
    }
}
