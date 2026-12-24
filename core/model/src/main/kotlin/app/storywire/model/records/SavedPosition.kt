package app.storywire.model.records

import java.security.MessageDigest

/** A durable, identity-based coordinate within a book's media layout. */
data class SavedPosition(
    val recordBookId: String,
    val partId: String,
    val offsetMs: Long,
    val wholeBookMs: Long?,
    val layoutRevision: String,
)

data class LayoutPart(val id: String, val durationMs: Long?)

data class MediaLayout(val revision: String, val parts: List<LayoutPart>) {
    companion object {
        /** Creates a layout whose revision is stable for its ordered coordinates. */
        fun fromParts(parts: List<LayoutPart>): MediaLayout =
            MediaLayout(revisionFor(parts), parts)

        /**
         * Derives an identity from ordered stable part IDs and known durations.
         * Length prefixes keep concatenated IDs and duration fields unambiguous.
         */
        fun revisionFor(parts: List<LayoutPart>): String {
            val canonical = buildString {
                parts.forEach { part ->
                    append(part.id.length)
                    append(':')
                    append(part.id)
                    append(':')
                    if (part.durationMs == null) append('u') else append("d").append(part.durationMs)
                    append(';')
                }
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
            return digest.joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }
    }
}
