package com.omnitome.model.records

import org.junit.Assert.assertEquals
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
}
