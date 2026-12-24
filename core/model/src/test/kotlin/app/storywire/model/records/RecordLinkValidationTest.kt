package app.storywire.model.records

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordLinkValidationTest {
    private val source = MediaLayout(
        "source-revision",
        listOf(LayoutPart("source-p1", 5000), LayoutPart("source-p2", null)),
    )
    private val target = MediaLayout(
        "target-revision",
        listOf(LayoutPart("target-p1", 6000), LayoutPart("target-p2", 7000)),
    )

    @Test
    fun validMappingReturnsRevisionsAndImmutableCopy() {
        val mapping = linkedMapOf("source-p1" to "target-p1", "source-p2" to "target-p2")

        val result = RecordLinkValidation.validate(source, target, mapping)

        assertTrue(result.isSuccess)
        assertEquals(
            ValidatedRecordLink("source-revision", "target-revision", mapping),
            result.getOrThrow(),
        )
    }

    @Test
    fun unknownSourceIsRejected() {
        val result = RecordLinkValidation.validate(
            source,
            target,
            mapOf("source-p1" to "target-p1", "missing-source" to "target-p2"),
        )

        assertFailureContaining(result, "unknown source")
    }

    @Test
    fun unknownTargetIsRejected() {
        val result = RecordLinkValidation.validate(
            source,
            target,
            mapOf("source-p1" to "target-p1", "source-p2" to "missing-target"),
        )

        assertFailureContaining(result, "unknown target")
    }

    @Test
    fun duplicateTargetIsRejected() {
        val result = RecordLinkValidation.validate(
            source,
            target,
            mapOf("source-p1" to "target-p1", "source-p2" to "target-p1"),
        )

        assertFailureContaining(result, "more than once")
    }

    @Test
    fun partialMappingIsRejected() {
        val result = RecordLinkValidation.validate(source, target, mapOf("source-p1" to "target-p1"))

        assertFailureContaining(result, "missing source")
    }

    @Test
    fun emptyMappingIsRejected() {
        val result = RecordLinkValidation.validate(source, target, emptyMap())

        assertFailureContaining(result, "must not be empty")
    }

    private fun assertFailureContaining(result: Result<*>, text: String) {
        assertTrue("Expected validation failure", result.isFailure)
        assertTrue(
            "Expected failure message to contain '$text'",
            result.exceptionOrNull()?.message?.contains(text, ignoreCase = true) == true,
        )
    }
}
