package app.storywire.data.local.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.OperationStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ArchiveCodecTest {
    private val codec = ArchiveCodec()

    @Test
    fun multipartPendingArchiveRoundTripsExactly() = runBlocking {
        val output = ByteArrayOutputStream()
        codec.write(fixture(), output)

        val decoded = codec.read(ByteArrayInputStream(output.toByteArray()))

        assertEquals(fixture(), decoded)
        assertEquals("content://looks-like-a-uri-but-is-only-a-note", decoded.bookmarks.single().note)
    }

    @Test
    fun sanitizedResourceFixtureIsReadableAndRemainsInert() = runBlocking {
        val input = requireNotNull(ArchiveCodecTest::class.java.classLoader?.getResourceAsStream("records/multipart-interrupted-pending.json"))
        val decoded = codec.read(input)

        assertEquals(fixture(), decoded)
        assertEquals("content://looks-like-a-uri-but-is-only-a-note", decoded.bookmarks.single().note)
    }

    @Test
    fun duplicateKeysAndMalformedTrailingContentAreRejected() = runBlocking {
        val duplicate = """{"format":"storywire-records","format":"storywire-records","version":1,"books":[],"layouts":[],"bookmarks":[],"sessions":[],"events":[]}"""
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(duplicate.bytes()) } }

        val valid = ByteArrayOutputStream().also { runBlocking { codec.write(ArchiveDocument(), it) } }.toByteArray()
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(ByteArrayInputStream(valid + "{}".toByteArray())) } }
        Unit
    }

    @Test
    fun fractionalOverflowAndNegativeCoordinatesAreRejected() = runBlocking {
        val valid = ByteArrayOutputStream().also { runBlocking { codec.write(fixture(), it) } }.toString(Charsets.UTF_8.name())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(valid.replace("5000", "5000.5").bytes()) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(valid.replace("5000", "9223372036854775808").bytes()) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(valid.replace("5000", "-1").bytes()) } }
        Unit
    }

    @Test
    fun invalidUtf8IsRejected() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { codec.read(ByteArrayInputStream(byteArrayOf('{'.code.toByte(), 0xc3.toByte(), 0x28))) }
        }
        Unit
    }

    @Test
    fun unsupportedVersionUnknownFieldsAndByteLimitAreRejected() = runBlocking {
        val version = """{"format":"storywire-records","version":2,"books":[],"layouts":[],"bookmarks":[],"sessions":[],"events":[]}"""
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(version.bytes()) } }
        val unknown = """{"format":"storywire-records","version":1,"uri":"file:///secret","books":[],"layouts":[],"bookmarks":[],"sessions":[],"events":[]}"""
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(unknown.bytes()) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { codec.read(WhitespaceStream(ArchiveValidator.MAX_BYTES + 1L)) } }
        Unit
    }

    @Test
    fun eachTopLevelRecordArrayEnforcesTheRecordBudgetBeforeMaterializingAnItem() = runBlocking {
        val fixture = requireNotNull(ArchiveCodecTest::class.java.classLoader?.getResourceAsStream("records/oversized-record-limit.json"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val limited = ArchiveCodec(maxRecords = 0L)
        listOf("books", "layouts", "bookmarks", "sessions", "events").forEach { arrayName ->
            val input = fixture.replace("\"$arrayName\":[]", "\"$arrayName\":[{}]").bytes()
            val error = assertThrows(IllegalArgumentException::class.java) { runBlocking { limited.read(input) } }
            assertTrue(error.message.orEmpty().contains("record limit"))
        }
    }

    @Test
    fun parsingCancellationPropagatesUnchanged() = runBlocking {
        val cancellation = CancellationException("cancel parsing")
        val input = object : InputStream() {
            override fun read(): Int = throw cancellation
        }

        val thrown = assertThrows(CancellationException::class.java) {
            runBlocking { ArchiveCodec(ioDispatcher = Dispatchers.Unconfined).read(input) }
        }
        assertTrue(thrown === cancellation)
    }

    private fun String.bytes() = ByteArrayInputStream(toByteArray(Charsets.UTF_8))

    private class WhitespaceStream(private val size: Long) : InputStream() {
        private var emitted = 0L

        override fun read(): Int {
            if (emitted == size) return -1
            emitted++
            return ' '.code
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (emitted == size) return -1
            val amount = minOf(length.toLong(), size - emitted).toInt()
            java.util.Arrays.fill(buffer, offset, offset + amount, ' '.code.toByte())
            emitted += amount
            return amount
        }
    }

    private fun fixture() = ArchiveDocument(
        books = listOf(ArchiveBook("book-1", "catalog-1", "Multipart", "Author", "layout-1")),
        layouts = listOf(ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", 60_000L), ArchivePart("part-2", null)))),
        bookmarks = listOf(
            ArchiveBookmark(
                "bookmark-1",
                ArchivePosition("book-1", "part-2", 5_000L, 65_000L, "layout-1"),
                "A place",
                "content://looks-like-a-uri-but-is-only-a-note",
                10L,
                11L,
            ),
        ),
        sessions = listOf(ArchiveSession("session-1", "book-1", 1L, null, interrupted = true, navigationOnly = false, sessionOrdinal = 1L)),
        events = listOf(
            ArchiveEvent(
                "event-1", "session-1", 0L, 10L, EventKind.SEEK,
                ArchivePosition("book-1", "part-2", 1_000L, 61_000L, "layout-1"),
                ArchivePosition("book-1", "part-2", 5_000L, 65_000L, "layout-1"),
                null,
                OperationStatus.PENDING,
                "interrupted",
                null,
            ),
        ),
    )
}
