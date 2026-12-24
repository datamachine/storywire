package app.storywire.model.records

sealed interface PositionResolution {
    data class Resolved(val partIndex: Int, val offsetMs: Long) : PositionResolution
    data class Unresolved(val reason: String) : PositionResolution
}

/** Resolves saved coordinates only when the current layout proves they are safe to use. */
object PositionResolver {
    /**
     * Resolves a saved position against [layout].
     *
     * A position from the same layout revision keeps the original stable part
     * ID. A position from another revision requires an explicit mapping that
     * was validated by the record-linking workflow, and the approved revision
     * must be this layout's revision. No part title, duration, or index is
     * treated as identity.
     */
    fun resolve(
        position: SavedPosition,
        layout: MediaLayout,
        approvedMapping: Map<String, String> = emptyMap(),
        approvedRevision: String? = null,
    ): PositionResolution {
        val targetPartId = if (position.layoutRevision == layout.revision) {
            position.partId
        } else {
            if (approvedRevision != layout.revision) {
                return PositionResolution.Unresolved("Audio layout needs review")
            }
            approvedMapping[position.partId]
                ?: return PositionResolution.Unresolved("Audio layout needs review")
        }
        val index = layout.parts.indexOfFirst { it.id == targetPartId }
        if (position.offsetMs < 0L || index < 0) {
            return PositionResolution.Unresolved("Audio layout needs review")
        }

        val duration = layout.parts[index].durationMs
        if (duration != null && (duration < 0L || position.offsetMs > duration)) {
            return PositionResolution.Unresolved("Position exceeds this part")
        }
        return PositionResolution.Resolved(index, position.offsetMs)
    }
}
