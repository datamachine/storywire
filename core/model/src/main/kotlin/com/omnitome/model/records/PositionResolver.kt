package com.omnitome.model.records

sealed interface PositionResolution {
    data class Resolved(val partIndex: Int, val offsetMs: Long) : PositionResolution
    data class Unresolved(val reason: String) : PositionResolution
}

/** Resolves saved coordinates only when the current layout proves they are safe to use. */
object PositionResolver {
    fun resolve(position: SavedPosition, layout: MediaLayout): PositionResolution {
        val index = layout.parts.indexOfFirst { it.id == position.partId }
        if (position.offsetMs < 0L || index < 0 || position.layoutRevision != layout.revision) {
            return PositionResolution.Unresolved("Audio layout needs review")
        }

        val duration = layout.parts[index].durationMs
        if (duration != null && (duration < 0L || position.offsetMs > duration)) {
            return PositionResolution.Unresolved("Position exceeds this part")
        }
        return PositionResolution.Resolved(index, position.offsetMs)
    }
}
