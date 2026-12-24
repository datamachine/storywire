package app.storywire.data.local.records

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import app.storywire.model.records.EventKind
import app.storywire.model.records.OperationStatus
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Streaming JSON codec for the deliberately small and portable archive format. */
class ArchiveCodec(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxRecords: Long = ArchiveValidator.MAX_RECORDS,
) {
    init {
        require(maxRecords in 0L..ArchiveValidator.MAX_RECORDS) { "Record limit is outside archive bounds" }
    }

    suspend fun read(input: InputStream): ArchiveDocument = withContext(ioDispatcher) {
        val bounded = BoundedInputStream(input, ArchiveValidator.MAX_BYTES)
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val reader = JsonReader(InputStreamReader(bounded, decoder))
        reader.isLenient = false
        val document = try {
            readDocument(reader, RecordBudget(maxRecords))
        } catch (error: CancellationException) {
            throw error
        } catch (error: ArchiveFormatException) {
            throw error
        } catch (error: ArchiveLimitException) {
            throw error
        } catch (error: CharacterCodingException) {
            throw ArchiveFormatException("Archive is not valid UTF-8", error)
        } catch (error: IOException) {
            throw ArchiveFormatException("Malformed archive JSON", error)
        } catch (error: IllegalStateException) {
            throw ArchiveFormatException("Malformed archive JSON", error)
        } catch (error: IllegalArgumentException) {
            throw ArchiveFormatException("Malformed archive JSON", error)
        }
        ArchiveValidator.validate(document)
        document
    }

    suspend fun write(document: ArchiveDocument, output: OutputStream) = withContext(ioDispatcher) {
        ArchiveValidator.validate(document)
        val writer = JsonWriter(OutputStreamWriter(BoundedOutputStream(output, ArchiveValidator.MAX_BYTES), StandardCharsets.UTF_8))
        writer.isLenient = false
        writer.beginObject()
        writer.name("format").value(document.format)
        writer.name("version").value(document.version.toLong())
        writer.name("books").beginArray()
        document.books.forEach { book ->
            coroutineContext.ensureActive()
            writeBook(writer, book)
        }
        writer.endArray()
        writer.name("layouts").beginArray()
        document.layouts.forEach { layout ->
            coroutineContext.ensureActive()
            writeLayout(writer, layout)
        }
        writer.endArray()
        writer.name("bookmarks").beginArray()
        document.bookmarks.forEach { bookmark ->
            coroutineContext.ensureActive()
            writeBookmark(writer, bookmark)
        }
        writer.endArray()
        writer.name("sessions").beginArray()
        document.sessions.forEach { session ->
            coroutineContext.ensureActive()
            writeSession(writer, session)
        }
        writer.endArray()
        writer.name("events").beginArray()
        document.events.forEach { event ->
            coroutineContext.ensureActive()
            writeEvent(writer, event)
        }
        writer.endArray()
        writer.endObject()
        writer.flush()
    }

    private suspend fun readDocument(reader: JsonReader, budget: RecordBudget): ArchiveDocument {
        val fields = Fields(reader, setOf("format", "version", "books", "layouts", "bookmarks", "sessions", "events"))
        var format: String? = null
        var version: Long? = null
        var books: List<ArchiveBook>? = null
        var layouts: List<ArchiveLayout>? = null
        var bookmarks: List<ArchiveBookmark>? = null
        var sessions: List<ArchiveSession>? = null
        var events: List<ArchiveEvent>? = null
        fields.readObject {
            when (it) {
                "format" -> format = requiredString(reader, "format")
                "version" -> version = integer(reader, "version")
                "books" -> books = readArray(reader, budget) { readBook(reader, budget) }
                "layouts" -> layouts = readArray(reader, budget) { readLayout(reader, budget) }
                "bookmarks" -> bookmarks = readArray(reader, budget) { budget.consume(); readBookmark(reader) }
                "sessions" -> sessions = readArray(reader, budget) { budget.consume(); readSession(reader) }
                "events" -> events = readArray(reader, budget) { budget.consume(); readEvent(reader) }
            }
        }
        requireField(format, "format")
        requireField(version, "version")
        requireField(books, "books")
        requireField(layouts, "layouts")
        requireField(bookmarks, "bookmarks")
        requireField(sessions, "sessions")
        requireField(events, "events")
        if (reader.peek() != JsonToken.END_DOCUMENT) throw ArchiveFormatException("Trailing archive content")
        val intVersion = version!!.let {
            require(it in Int.MIN_VALUE..Int.MAX_VALUE) { "Archive version overflows Int" }
            it.toInt()
        }
        return ArchiveDocument(format!!, intVersion, books!!, layouts!!, bookmarks!!, sessions!!, events!!)
    }

    private suspend fun readBook(reader: JsonReader, budget: RecordBudget): ArchiveBook {
        budget.consume()
        val fields = Fields(reader, setOf("id", "catalogBookId", "title", "author", "currentLayoutRevision", "legacyRecovery"))
        var id: String? = null
        var catalogBookId: String? = null
        var title: String? = null
        var author: String? = null
        var currentLayoutRevision: String? = null
        var legacyRecovery: ArchiveLegacyRecovery? = null
        var hasCatalogBookId = false
        var hasAuthor = false
        var hasLegacyRecovery = false
        fields.readObject {
            when (it) {
                "id" -> id = requiredString(reader, "book id")
                "catalogBookId" -> { hasCatalogBookId = true; catalogBookId = nullableString(reader) }
                "title" -> title = requiredString(reader, "book title")
                "author" -> { hasAuthor = true; author = nullableString(reader) }
                "currentLayoutRevision" -> currentLayoutRevision = requiredString(reader, "layout revision")
                "legacyRecovery" -> { hasLegacyRecovery = true; legacyRecovery = nullable(reader) { readLegacyRecovery(reader) } }
            }
        }
        require(hasCatalogBookId) { "Missing catalog book ID" }
        require(hasAuthor) { "Missing book author" }
        require(hasLegacyRecovery) { "Missing legacy recovery" }
        return ArchiveBook(
            requireField(id, "book id"), catalogBookId, requireField(title, "book title"),
            author, requireField(currentLayoutRevision, "current layout revision"), legacyRecovery,
        )
    }

    private suspend fun readLegacyRecovery(reader: JsonReader): ArchiveLegacyRecovery {
        val fields = Fields(reader, setOf("position", "updatedAtMs"))
        var position: ArchivePosition? = null
        var updatedAtMs: Long? = null
        fields.readObject {
            when (it) {
                "position" -> position = readPosition(reader)
                "updatedAtMs" -> updatedAtMs = integer(reader, "legacy recovery update time")
            }
        }
        return ArchiveLegacyRecovery(requireField(position, "legacy recovery position"), requireField(updatedAtMs, "legacy recovery update time"))
    }

    private suspend fun readLayout(reader: JsonReader, budget: RecordBudget): ArchiveLayout {
        budget.consume()
        val fields = Fields(reader, setOf("recordBookId", "revision", "parts"))
        var recordBookId: String? = null
        var revision: String? = null
        var parts: List<ArchivePart>? = null
        fields.readObject {
            when (it) {
                "recordBookId" -> recordBookId = requiredString(reader, "layout book id")
                "revision" -> revision = requiredString(reader, "layout revision")
                "parts" -> parts = readArray(reader, budget) { readPart(reader, budget) }
            }
        }
        return ArchiveLayout(requireField(recordBookId, "layout book id"), requireField(revision, "layout revision"), requireField(parts, "layout parts"))
    }

    private suspend fun readPart(reader: JsonReader, budget: RecordBudget): ArchivePart {
        budget.consume()
        val fields = Fields(reader, setOf("id", "durationMs"))
        var id: String? = null
        var durationMs: Long? = null
        var hasDuration = false
        fields.readObject {
            when (it) {
                "id" -> id = requiredString(reader, "part id")
                "durationMs" -> {
                    hasDuration = true
                    durationMs = nullableLong(reader, "part duration")
                }
            }
        }
        require(hasDuration) { "Missing part duration" }
        return ArchivePart(requireField(id, "part id"), durationMs)
    }

    private suspend fun readPosition(reader: JsonReader): ArchivePosition {
        val fields = Fields(reader, setOf("recordBookId", "partId", "offsetMs", "wholeBookMs", "layoutRevision"))
        var recordBookId: String? = null
        var partId: String? = null
        var offsetMs: Long? = null
        var wholeBookMs: Long? = null
        var layoutRevision: String? = null
        var hasWholeBookMs = false
        fields.readObject {
            when (it) {
                "recordBookId" -> recordBookId = requiredString(reader, "position book id")
                "partId" -> partId = requiredString(reader, "position part id")
                "offsetMs" -> offsetMs = integer(reader, "position offset")
                "wholeBookMs" -> { hasWholeBookMs = true; wholeBookMs = nullableLong(reader, "whole-book position") }
                "layoutRevision" -> layoutRevision = requiredString(reader, "position layout revision")
            }
        }
        require(hasWholeBookMs) { "Missing whole-book position" }
        return ArchivePosition(
            requireField(recordBookId, "position book id"), requireField(partId, "position part id"),
            requireField(offsetMs, "position offset"), wholeBookMs, requireField(layoutRevision, "position layout revision"),
        )
    }

    private suspend fun readBookmark(reader: JsonReader): ArchiveBookmark {
        val fields = Fields(reader, setOf("id", "position", "title", "note", "createdAtMs", "updatedAtMs"))
        var id: String? = null
        var position: ArchivePosition? = null
        var title: String? = null
        var note: String? = null
        var createdAtMs: Long? = null
        var updatedAtMs: Long? = null
        var hasTitle = false
        var hasNote = false
        fields.readObject {
            when (it) {
                "id" -> id = requiredString(reader, "bookmark id")
                "position" -> position = readPosition(reader)
                "title" -> { hasTitle = true; title = nullableString(reader) }
                "note" -> { hasNote = true; note = nullableString(reader) }
                "createdAtMs" -> createdAtMs = integer(reader, "bookmark creation time")
                "updatedAtMs" -> updatedAtMs = integer(reader, "bookmark update time")
            }
        }
        require(hasTitle) { "Missing bookmark title" }
        require(hasNote) { "Missing bookmark note" }
        return ArchiveBookmark(requireField(id, "bookmark id"), requireField(position, "bookmark position"), title, note, requireField(createdAtMs, "bookmark creation time"), requireField(updatedAtMs, "bookmark update time"))
    }

    private suspend fun readSession(reader: JsonReader): ArchiveSession {
        val fields = Fields(reader, setOf("id", "recordBookId", "startedAtMs", "endedAtMs", "interrupted", "navigationOnly", "sessionOrdinal"))
        var id: String? = null
        var recordBookId: String? = null
        var startedAtMs: Long? = null
        var endedAtMs: Long? = null
        var interrupted: Boolean? = null
        var navigationOnly: Boolean? = null
        var sessionOrdinal: Long? = null
        var hasEndedAtMs = false
        fields.readObject {
            when (it) {
                "id" -> id = requiredString(reader, "session id")
                "recordBookId" -> recordBookId = requiredString(reader, "session book id")
                "startedAtMs" -> startedAtMs = integer(reader, "session start time")
                "endedAtMs" -> { hasEndedAtMs = true; endedAtMs = nullableLong(reader, "session end time") }
                "interrupted" -> interrupted = boolean(reader, "session interrupted")
                "navigationOnly" -> navigationOnly = boolean(reader, "session navigation flag")
                "sessionOrdinal" -> sessionOrdinal = integer(reader, "session ordinal")
            }
        }
        require(hasEndedAtMs) { "Missing session end time" }
        return ArchiveSession(requireField(id, "session id"), requireField(recordBookId, "session book id"), requireField(startedAtMs, "session start time"), endedAtMs, requireField(interrupted, "session interrupted"), requireField(navigationOnly, "session navigation flag"), requireField(sessionOrdinal, "session ordinal"))
    }

    private suspend fun readEvent(reader: JsonReader): ArchiveEvent {
        val fields = Fields(reader, setOf("id", "sessionId", "sequence", "atMs", "kind", "origin", "requested", "actual", "status", "reason", "relatedEventId"))
        var id: String? = null
        var sessionId: String? = null
        var sequence: Long? = null
        var atMs: Long? = null
        var kind: EventKind? = null
        var origin: ArchivePosition? = null
        var requested: ArchivePosition? = null
        var actual: ArchivePosition? = null
        var status: OperationStatus? = null
        var reason: String? = null
        var relatedEventId: String? = null
        var hasRequested = false
        var hasActual = false
        var hasReason = false
        var hasRelated = false
        fields.readObject {
            when (it) {
                "id" -> id = requiredString(reader, "event id")
                "sessionId" -> sessionId = requiredString(reader, "event session id")
                "sequence" -> sequence = integer(reader, "event sequence")
                "atMs" -> atMs = integer(reader, "event time")
                "kind" -> kind = enum(reader, "event kind") { EventKind.valueOf(it) }
                "origin" -> origin = readPosition(reader)
                "requested" -> { hasRequested = true; requested = nullable(reader) { readPosition(reader) } }
                "actual" -> { hasActual = true; actual = nullable(reader) { readPosition(reader) } }
                "status" -> status = enum(reader, "event status") { OperationStatus.valueOf(it) }
                "reason" -> { hasReason = true; reason = nullableString(reader) }
                "relatedEventId" -> { hasRelated = true; relatedEventId = nullableString(reader) }
            }
        }
        require(hasRequested) { "Missing event requested position" }
        require(hasActual) { "Missing event actual position" }
        require(hasReason) { "Missing event reason" }
        require(hasRelated) { "Missing related event ID" }
        return ArchiveEvent(requireField(id, "event id"), requireField(sessionId, "event session id"), requireField(sequence, "event sequence"), requireField(atMs, "event time"), requireField(kind, "event kind"), requireField(origin, "event origin"), requested, actual, requireField(status, "event status"), reason, relatedEventId)
    }

    private fun writeBook(writer: JsonWriter, book: ArchiveBook) {
        writer.beginObject().name("id").value(book.id).name("catalogBookId").writeNullable(book.catalogBookId)
            .name("title").value(book.title).name("author").writeNullable(book.author)
            .name("currentLayoutRevision").value(book.currentLayoutRevision).name("legacyRecovery")
        if (book.legacyRecovery == null) writer.nullValue() else writeLegacyRecovery(writer, book.legacyRecovery)
        writer.endObject()
    }

    private fun writeLegacyRecovery(writer: JsonWriter, recovery: ArchiveLegacyRecovery) {
        writer.beginObject().name("position"); writePosition(writer, recovery.position)
        writer.name("updatedAtMs").value(recovery.updatedAtMs).endObject()
    }

    private suspend fun writeLayout(writer: JsonWriter, layout: ArchiveLayout) {
        writer.beginObject().name("recordBookId").value(layout.recordBookId).name("revision").value(layout.revision)
            .name("parts").beginArray()
        layout.parts.forEach { part ->
            coroutineContext.ensureActive()
            writer.beginObject().name("id").value(part.id).name("durationMs").writeNullable(part.durationMs).endObject()
        }
        writer.endArray().endObject()
    }

    private fun writePosition(writer: JsonWriter, position: ArchivePosition) {
        writer.beginObject().name("recordBookId").value(position.recordBookId).name("partId").value(position.partId)
            .name("offsetMs").value(position.offsetMs).name("wholeBookMs").writeNullable(position.wholeBookMs)
            .name("layoutRevision").value(position.layoutRevision).endObject()
    }

    private fun writeBookmark(writer: JsonWriter, bookmark: ArchiveBookmark) {
        writer.beginObject().name("id").value(bookmark.id).name("position"); writePosition(writer, bookmark.position)
        writer.name("title").writeNullable(bookmark.title).name("note").writeNullable(bookmark.note)
            .name("createdAtMs").value(bookmark.createdAtMs).name("updatedAtMs").value(bookmark.updatedAtMs).endObject()
    }

    private fun writeSession(writer: JsonWriter, session: ArchiveSession) {
        writer.beginObject().name("id").value(session.id).name("recordBookId").value(session.recordBookId)
            .name("startedAtMs").value(session.startedAtMs).name("endedAtMs").writeNullable(session.endedAtMs)
            .name("interrupted").value(session.interrupted).name("navigationOnly").value(session.navigationOnly)
            .name("sessionOrdinal").value(session.sessionOrdinal).endObject()
    }

    private fun writeEvent(writer: JsonWriter, event: ArchiveEvent) {
        writer.beginObject().name("id").value(event.id).name("sessionId").value(event.sessionId)
            .name("sequence").value(event.sequence).name("atMs").value(event.atMs).name("kind").value(event.kind.name)
            .name("origin"); writePosition(writer, event.origin)
        writer.name("requested"); if (event.requested == null) writer.nullValue() else writePosition(writer, event.requested)
        writer.name("actual"); if (event.actual == null) writer.nullValue() else writePosition(writer, event.actual)
        writer.name("status").value(event.status.name).name("reason").writeNullable(event.reason)
            .name("relatedEventId").writeNullable(event.relatedEventId).endObject()
    }

    private fun JsonWriter.writeNullable(value: String?): JsonWriter = if (value == null) nullValue() else value(value)
    private fun JsonWriter.writeNullable(value: Long?): JsonWriter = if (value == null) nullValue() else value(value)

    private suspend fun <T> readArray(reader: JsonReader, budget: RecordBudget, readItem: suspend () -> T): List<T> {
        require(reader.peek() == JsonToken.BEGIN_ARRAY) { "Expected array" }
        reader.beginArray()
        val values = ArrayList<T>()
        while (reader.hasNext()) {
            coroutineContext.ensureActive()
            values += readItem()
        }
        reader.endArray()
        return values
    }

    private fun requiredString(reader: JsonReader, field: String): String {
        require(reader.peek() == JsonToken.STRING) { "Expected string for $field" }
        return reader.nextString()
    }

    private fun nullableString(reader: JsonReader): String? = if (reader.peek() == JsonToken.NULL) {
        reader.nextNull(); null
    } else requiredString(reader, "string")

    private fun nullableLong(reader: JsonReader, field: String): Long? = if (reader.peek() == JsonToken.NULL) {
        reader.nextNull(); null
    } else integer(reader, field)

    private fun integer(reader: JsonReader, field: String): Long {
        require(reader.peek() == JsonToken.NUMBER) { "Expected decimal integer for $field" }
        val token = reader.nextString()
        require(token.matches(Regex("-?(0|[1-9][0-9]*)"))) { "Expected decimal integer for $field" }
        return token.toLongOrNull() ?: throw ArchiveFormatException("Integer overflows Long for $field")
    }

    private fun boolean(reader: JsonReader, field: String): Boolean {
        require(reader.peek() == JsonToken.BOOLEAN) { "Expected boolean for $field" }
        return reader.nextBoolean()
    }

    private fun <T> enum(reader: JsonReader, field: String, parse: (String) -> T): T {
        val value = requiredString(reader, field)
        return try {
            parse(value)
        } catch (error: IllegalArgumentException) {
            throw ArchiveFormatException("Invalid $field: $value", error)
        }
    }

    private suspend fun <T> nullable(reader: JsonReader, read: suspend () -> T): T? = if (reader.peek() == JsonToken.NULL) {
        reader.nextNull(); null
    } else read()

    private fun <T> requireField(value: T?, field: String): T = value ?: throw ArchiveFormatException("Missing $field")

    private class Fields(private val reader: JsonReader, private val allowed: Set<String>) {
        private val seen = HashSet<String>()
        suspend fun readObject(consume: suspend (String) -> Unit) {
            require(reader.peek() == JsonToken.BEGIN_OBJECT) { "Expected object" }
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(name in allowed) { "Unknown archive field: $name" }
                require(seen.add(name)) { "Duplicate archive field: $name" }
                consume(name)
            }
            reader.endObject()
        }
    }

    private class RecordBudget(private val limit: Long, private var count: Long = 0L) {
        fun consume() {
            count++
            if (count > limit) throw ArchiveLimitException("Archive record limit exceeded")
        }
    }

    private class BoundedInputStream(private val source: InputStream, private val limit: Long) : InputStream() {
        private var count = 0L
        override fun read(): Int {
            if (count == limit) {
                val extra = source.read()
                if (extra >= 0) throw ArchiveLimitException("Archive exceeds ${limit} bytes")
                return -1
            }
            val value = source.read()
            if (value >= 0) count++
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
            if (length == 0) return 0
            if (count == limit) return read()
            val amount = minOf(length.toLong(), limit - count).toInt()
            val read = source.read(buffer, offset, amount)
            if (read > 0) count += read
            return read
        }
    }

    private class BoundedOutputStream(private val target: OutputStream, private val limit: Long) : OutputStream() {
        private var count = 0L
        override fun write(value: Int) = write(byteArrayOf(value.toByte()))
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            if (length.toLong() > limit - count) throw ArchiveLimitException("Archive exceeds ${limit} bytes")
            target.write(buffer, offset, length)
            count += length
        }
    }
}

class ArchiveFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)
class ArchiveLimitException(message: String) : IllegalArgumentException(message)
