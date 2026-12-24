package app.storywire.model.records

/**
 * An explicit, validated one-to-one link between two media layouts.
 *
 * The map keys are source part IDs and values are target part IDs. Both
 * layouts must have nonblank, unique part IDs; every source part must be
 * represented exactly once; every mapped target must exist; and no target
 * may be selected more than once. The link carries the revisions so callers
 * can pass the approved target revision alongside the mapping when resolving
 * saved positions.
 */
data class ValidatedRecordLink(
    val sourceRevision: String,
    val targetRevision: String,
    val sourceToTargetPartIds: Map<String, String>,
)

/** Validates user-supplied part mappings without throwing for invalid input. */
object RecordLinkValidation {
    /**
     * Returns a validated link only for a complete one-to-one mapping from
     * [source] to [target]. Invalid layouts or ordinary user input produce a
     * failed [Result] with a descriptive [IllegalArgumentException].
     */
    fun validate(
        source: MediaLayout,
        target: MediaLayout,
        mapping: Map<String, String>,
    ): Result<ValidatedRecordLink> {
        val sourceIdsResult = uniquePartIds(source, "source")
        if (sourceIdsResult.isFailure) return Result.failure(sourceIdsResult.exceptionOrNull()!!)
        val targetIdsResult = uniquePartIds(target, "target")
        if (targetIdsResult.isFailure) return Result.failure(targetIdsResult.exceptionOrNull()!!)

        val sourceIds = sourceIdsResult.getOrThrow()
        val targetIds = targetIdsResult.getOrThrow()
        if (mapping.isEmpty()) {
            return failure("Part mapping must not be empty")
        }

        mapping.forEach { (sourceId, targetId) ->
            if (sourceId.isBlank() || targetId.isBlank()) {
                return failure("Part mapping contains a blank source or target ID")
            }
            if (sourceId !in sourceIds) {
                return failure("Part mapping contains unknown source part: $sourceId")
            }
            if (targetId !in targetIds) {
                return failure("Part mapping contains unknown target part: $targetId")
            }
        }

        val duplicateTarget = mapping.values
            .groupingBy { it }
            .eachCount()
            .entries
            .firstOrNull { it.value > 1 }
            ?.key
        if (duplicateTarget != null) {
            return failure("Part mapping selects target part more than once: $duplicateTarget")
        }

        val missingSourceIds = sourceIds.filterNot(mapping::containsKey)
        if (missingSourceIds.isNotEmpty()) {
            return failure("Part mapping is missing source parts: ${missingSourceIds.joinToString()}")
        }
        if (mapping.size != sourceIds.size) {
            return failure("Part mapping must cover only source layout parts")
        }

        return Result.success(
            ValidatedRecordLink(
                sourceRevision = source.revision,
                targetRevision = target.revision,
                sourceToTargetPartIds = mapping.toMap(),
            ),
        )
    }

    private fun uniquePartIds(layout: MediaLayout, label: String): Result<List<String>> {
        val blank = layout.parts.firstOrNull { it.id.isBlank() }
        if (blank != null) {
            return failure("$label layout contains a blank part ID")
        }
        val duplicate = layout.parts
            .groupingBy { it.id }
            .eachCount()
            .entries
            .firstOrNull { it.value > 1 }
            ?.key
        if (duplicate != null) {
            return failure("$label layout contains duplicate part ID: $duplicate")
        }
        return Result.success(layout.parts.map(LayoutPart::id))
    }

    private fun <T> failure(message: String): Result<T> =
        Result.failure(IllegalArgumentException(message))
}
