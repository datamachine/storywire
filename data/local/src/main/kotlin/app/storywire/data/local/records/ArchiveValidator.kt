package app.storywire.data.local.records

/** Pure validation for an archive after its streaming syntax has been decoded. */
object ArchiveValidator {
    const val MAX_BYTES: Long = 100L * 1024 * 1024
    const val MAX_RECORDS: Long = 1_000_000L

    fun supportsVersion(version: Int): Boolean = version == ArchiveDocument.VERSION

    fun validate(document: ArchiveDocument) {
        var recordCount = 0L
        fun count(amount: Int) {
            recordCount += amount.toLong()
            require(recordCount <= MAX_RECORDS) { "Archive record limit exceeded" }
        }
        count(document.books.size)
        count(document.layouts.size)
        document.layouts.forEach { count(it.parts.size) }
        count(document.bookmarks.size)
        count(document.sessions.size)
        count(document.events.size)
        require(document.format == ArchiveDocument.FORMAT) { "Unsupported archive format" }
        require(supportsVersion(document.version)) { "Unsupported archive version: ${document.version}" }

        val books = unique(document.books.map { it.id }, "book ID")
        val layouts = unique(document.layouts.map { it.recordBookId to it.revision }, "layout identity")
        val layoutIndex = document.layouts.associateBy { it.recordBookId to it.revision }
        unique(document.bookmarks.map { it.id }, "bookmark ID")
        val sessions = unique(document.sessions.map { it.id }, "session ID")
        val events = unique(document.events.map { it.id }, "event ID")
        val sequences = HashSet<Pair<String, Long>>()
        val ordinals = HashSet<Pair<String, Long>>()

        document.books.forEach { book ->
            id(book.id, "book ID")
            book.catalogBookId?.let { id(it, "catalog book ID") }
            require(book.currentLayoutRevision.isNotBlank()) { "Book has no current layout revision" }
            require((book.id to book.currentLayoutRevision) in layouts) {
                "Book ${book.id} references a missing current layout"
            }
            book.legacyRecovery?.let { recovery ->
                require(recovery.updatedAtMs >= 0L) { "Legacy recovery timestamp is negative" }
                position(recovery.position, books, layouts, layoutIndex, book.id)
            }
        }

        document.layouts.forEach { layout ->
            require(layout.recordBookId in books) { "Layout references a missing book" }
            id(layout.revision, "layout revision")
            val partIds = unique(layout.parts.map { it.id }, "part ID")
            layout.parts.forEach { part ->
                id(part.id, "part ID")
                require(part.durationMs == null || part.durationMs >= 0L) { "Part duration is negative" }
            }
            require(partIds.size == layout.parts.size) { "Duplicate part ID" }
        }

        document.bookmarks.forEach { bookmark ->
            id(bookmark.id, "bookmark ID")
            require(bookmark.createdAtMs >= 0L) { "Bookmark creation time is negative" }
            require(bookmark.updatedAtMs >= 0L) { "Bookmark update time is negative" }
            position(bookmark.position, books, layouts, layoutIndex)
        }

        document.sessions.forEach { session ->
            id(session.id, "session ID")
            require(session.recordBookId in books) { "Session references a missing book" }
            require(session.startedAtMs >= 0L) { "Session start time is negative" }
            require(session.endedAtMs == null || session.endedAtMs >= 0L) { "Session end time is negative" }
            require(session.sessionOrdinal >= 0L) { "Session ordinal is negative" }
            require(ordinals.add(session.recordBookId to session.sessionOrdinal)) {
                "Duplicate session ordinal for book ${session.recordBookId}"
            }
        }

        document.events.forEach { event ->
            id(event.id, "event ID")
            val session = document.sessions.firstOrNull { it.id == event.sessionId }
            require(session != null) { "Event references a missing session" }
            require(sequences.add(event.sessionId to event.sequence)) {
                "Duplicate event sequence for session ${event.sessionId}"
            }
            require(event.sequence >= 0L) { "Event sequence is negative" }
            require(event.atMs >= 0L) { "Event timestamp is negative" }
            position(event.origin, books, layouts, layoutIndex, session.recordBookId)
            event.requested?.let { position(it, books, layouts, layoutIndex, session.recordBookId) }
            event.actual?.let { position(it, books, layouts, layoutIndex, session.recordBookId) }
            event.relatedEventId?.let { related ->
                require(related in events) { "Event references a missing related event" }
                require(related != event.id) { "Event cannot relate to itself" }
            }
        }
    }

    private fun position(
        position: ArchivePosition,
        books: Set<String>,
        layouts: Set<Pair<String, String>>,
        layoutIndex: Map<Pair<String, String>, ArchiveLayout>,
        expectedBookId: String? = null,
    ) {
        id(position.recordBookId, "position record book ID")
        id(position.partId, "position part ID")
            id(position.layoutRevision, "position layout revision")
        require(position.recordBookId in books) { "Position references a missing book" }
        require(expectedBookId == null || position.recordBookId == expectedBookId) {
            "Position belongs to another record book"
        }
        require(position.offsetMs >= 0L) { "Position offset is negative" }
        require(position.wholeBookMs == null || position.wholeBookMs >= 0L) {
            "Whole-book position is negative"
        }
        require((position.recordBookId to position.layoutRevision) in layouts) {
            "Position references a missing layout"
        }
        val layout = layoutIndex[position.recordBookId to position.layoutRevision]
        requireNotNull(layout) { "Position references a missing layout" }
        require(layout.parts.any { it.id == position.partId }) {
            "Position references a missing part"
        }
        val duration = layout.parts.first { it.id == position.partId }.durationMs
        require(duration == null || position.offsetMs <= duration) {
            "Position exceeds its part duration"
        }
    }

    private fun id(value: String, label: String) {
        require(value.isNotBlank()) { "$label is blank" }
    }

    private fun <T> unique(values: List<T>, label: String): Set<T> {
        val result = values.toHashSet()
        require(result.size == values.size) { "Duplicate $label" }
        return result
    }
}
