package com.omnitome.model.records

/** A durable, identity-based coordinate within a book's media layout. */
data class SavedPosition(
    val recordBookId: String,
    val partId: String,
    val offsetMs: Long,
    val wholeBookMs: Long?,
    val layoutRevision: String,
)

data class LayoutPart(val id: String, val durationMs: Long?)

data class MediaLayout(val revision: String, val parts: List<LayoutPart>)
