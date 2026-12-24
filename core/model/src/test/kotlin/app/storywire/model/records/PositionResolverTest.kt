package app.storywire.model.records

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionResolverTest {
    @Test
    fun sameLayoutResolvesStablePart() {
        val saved = SavedPosition("book", "p2", 1200, 6200, "v1")
        val layout = MediaLayout("v1", listOf(LayoutPart("p1", 5000), LayoutPart("p2", 5000)))

        assertEquals(PositionResolution.Resolved(1, 1200), PositionResolver.resolve(saved, layout))
    }

    @Test
    fun missingPartDoesNotSilentlyClamp() {
        val saved = SavedPosition("book", "old", 1000, 1000, "v1")
        val layout = MediaLayout("v2", listOf(LayoutPart("new", 5000)))

        assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
    }

    @Test
    fun stablePartResolvesWithoutWholeBookDuration() {
        val saved = SavedPosition("book", "p2", 1200, null, "v1")
        val layout = MediaLayout("v1", listOf(LayoutPart("p1", null), LayoutPart("p2", 5000)))

        assertEquals(PositionResolution.Resolved(1, 1200), PositionResolver.resolve(saved, layout))
    }

    @Test
    fun matchedPartWithUnknownDurationRemainsUsable() {
        val parts = listOf(LayoutPart("p1", null))
        val layout = MediaLayout.fromParts(parts)
        val saved = SavedPosition("book", "p1", 1200, null, layout.revision)

        assertEquals(PositionResolution.Resolved(0, 1200), PositionResolver.resolve(saved, layout))
    }

    @Test
    fun canonicalRevisionChangesWhenPartOrderChanges() {
        val first = listOf(LayoutPart("p1", 1000), LayoutPart("p2", 2000))
        val reordered = listOf(LayoutPart("p2", 2000), LayoutPart("p1", 1000))

        assertNotEquals(MediaLayout.revisionFor(first), MediaLayout.revisionFor(reordered))
    }

    @Test
    fun canonicalRevisionChangesWhenKnownDurationChanges() {
        val original = listOf(LayoutPart("p1", 1000))
        val changed = listOf(LayoutPart("p1", 1001))

        assertNotEquals(MediaLayout.revisionFor(original), MediaLayout.revisionFor(changed))
    }

    @Test
    fun negativeOffsetIsUnresolved() {
        val saved = SavedPosition("book", "p1", -1, null, "v1")
        val layout = MediaLayout("v1", listOf(LayoutPart("p1", 5000)))

        assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
    }

    @Test
    fun offsetBeyondKnownDurationIsUnresolved() {
        val saved = SavedPosition("book", "p1", 5001, null, "v1")
        val layout = MediaLayout("v1", listOf(LayoutPart("p1", 5000)))

        assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
    }

    @Test
    fun unknownPrecedingDurationDoesNotPreventStablePartResolution() {
        val saved = SavedPosition("book", "p2", 1200, null, "v1")
        val layout = MediaLayout("v1", listOf(LayoutPart("p1", null), LayoutPart("p2", 5000)))

        assertEquals(PositionResolution.Resolved(1, 1200), PositionResolver.resolve(saved, layout))
    }

    @Test
    fun changedDurationRequiresReview() {
        val saved = SavedPosition("book", "p1", 1000, 1000, "v1")
        val layout = MediaLayout("v2", listOf(LayoutPart("p1", 6000)))

        assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
    }

    @Test
    fun reorderedPartRequiresReview() {
        val saved = SavedPosition("book", "p2", 1000, 6000, "v1")
        val layout = MediaLayout("v2", listOf(LayoutPart("p2", 5000), LayoutPart("p1", 5000)))

        assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
    }

    @Test
    fun incompatibleEditionRequiresReview() {
        val saved = SavedPosition("book", "p1", 1000, null, "edition-a")
        val layout = MediaLayout("edition-b", listOf(LayoutPart("p1", 5000)))

        assertTrue(PositionResolver.resolve(saved, layout) is PositionResolution.Unresolved)
    }

    @Test
    fun approvedMappingResolvesChangedRevisionToTargetIndex() {
        val saved = SavedPosition("book", "source-p2", 1200, null, "source-revision")
        val layout = MediaLayout(
            "target-revision",
            listOf(LayoutPart("target-p1", 5000), LayoutPart("target-p2", 5000)),
        )

        assertEquals(
            PositionResolution.Resolved(1, 1200),
            PositionResolver.resolve(
                saved,
                layout,
                approvedMapping = mapOf("source-p2" to "target-p2"),
                approvedRevision = "target-revision",
            ),
        )
    }

    @Test
    fun changedRevisionRequiresCurrentApprovedRevision() {
        val saved = SavedPosition("book", "source-p1", 1000, null, "source-revision")
        val layout = MediaLayout("target-revision", listOf(LayoutPart("target-p1", 5000)))

        assertTrue(
            PositionResolver.resolve(
                saved,
                layout,
                approvedMapping = mapOf("source-p1" to "target-p1"),
                approvedRevision = "stale-target-revision",
            ) is PositionResolution.Unresolved,
        )
    }

    @Test
    fun approvedMappingRejectsUnknownTarget() {
        val saved = SavedPosition("book", "source-p1", 1000, null, "source-revision")
        val layout = MediaLayout("target-revision", listOf(LayoutPart("target-p1", 5000)))

        assertTrue(
            PositionResolver.resolve(
                saved,
                layout,
                approvedMapping = mapOf("source-p1" to "missing-target"),
                approvedRevision = "target-revision",
            ) is PositionResolution.Unresolved,
        )
    }

    @Test
    fun approvedMappingValidatesAgainstTargetDuration() {
        val saved = SavedPosition("book", "source-p1", 5001, null, "source-revision")
        val layout = MediaLayout("target-revision", listOf(LayoutPart("target-p1", 5000)))

        assertTrue(
            PositionResolver.resolve(
                saved,
                layout,
                approvedMapping = mapOf("source-p1" to "target-p1"),
                approvedRevision = "target-revision",
            ) is PositionResolution.Unresolved,
        )
    }

    @Test
    fun sameRevisionIgnoresApprovedMappingAndUsesStablePart() {
        val saved = SavedPosition("book", "p1", 1200, null, "same-revision")
        val layout = MediaLayout("same-revision", listOf(LayoutPart("p1", 5000)))

        assertEquals(
            PositionResolution.Resolved(0, 1200),
            PositionResolver.resolve(
                saved,
                layout,
                approvedMapping = mapOf("p1" to "missing-target"),
                approvedRevision = "wrong-revision",
            ),
        )
    }
}
