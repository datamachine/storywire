package app.storywire.player.backup

import app.storywire.player.catalog.PersonalLibrary
import app.storywire.player.catalog.restorePersonal
import app.storywire.player.catalog.QueuePolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

import app.storywire.player.catalog.SavedBooks
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.records.ArchiveGateway
import app.storywire.data.local.ThemeMode
import app.storywire.data.local.records.ArchiveReport
import app.storywire.data.local.records.StagedArchive
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourceBookRef
import app.storywire.model.Book
import app.storywire.model.PlaybackProgress
import app.storywire.model.ShakeSensitivity
import app.storywire.model.ShakeSettings
import app.storywire.model.TransportSettings
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class BackupPreview(val matched: Int, val unmatched: Int, val conflicts: Int)

private data class RestorePlan(
    val progress: List<PlaybackProgress>,
    val speeds: Map<String, Float>,
    val saved: SavedBooks,
    val personal: PersonalLibrary?,
    val speed: Float,
    val theme: ThemeMode,
    val rewind: Boolean,
    val transport: TransportSettings,
    val shake: ShakeSettings,
    val preview: BackupPreview,
)

private const val STATE_LIMIT = 8 * 1024 * 1024

/** A full backup wraps the existing records format, preserving its staged bookmark conflict review. */
internal class ListeningBackup(
    private val container: AppContainer,
    private val records: ArchiveGateway = container.archiveGateway,
) : ArchiveGateway by records {
    private val prefs = container.preferencesStore
    private var merged: ArchiveReport? = null
    private var staged: Pair<String, RestorePlan>? = null
    val preview get() = staged?.second?.preview
    var replaceProgress = false
    var restoreSettings = false

    // Connection IDs change on a new phone. Include server, user, library and item in the
    // digest without exporting a server address, authentication data or connection config.
    private fun portableKey(ref: SourceBookRef): String? {
        val config = container.remoteConnectionRegistry.state.value.connections
            .map { it.config }.singleOrNull { it.connectionId == ref.account.connectionId && it.userId == ref.account.userId }
            ?: return null
        val server = config.serverIdentity?.takeIf { it.isNotBlank() } ?: config.address.trimEnd('/')
        val account = ref.account.copy(connectionId = "${config.provider.name}:$server")
        return SourceIdentity.bookId(ref.copy(account = account))
    }

    private suspend fun portableIds(): Map<String, String> {
        container.remoteConnectionRegistry.awaitRestored()
        return container.listening.snapshots.first().mapNotNull { entry ->
            entry.summary?.ref?.let { portableKey(it) }?.let { entry.item.id to it }
        }.toMap()
    }

    suspend fun write(output: OutputStream) = withContext(Dispatchers.IO) {
        val settings = prefs.transport.first()
        val shake = prefs.shakeSettings.first()
        val saved = container.listening.saved.value
        val portable = portableIds().toMutableMap()
        val bookIds = mutableSetOf<String>()
        val books = JSONArray()
        for (book in container.libraryRepository.observeBooks().first()) {
            book.sourceRef?.let { portableKey(it) }?.let { portable[book.id] = it }
            val row = JSONObject().put("id", book.id).put("title", book.title)
                .put("author", book.author.orEmpty()).put("parts", JSONArray(book.parts.map { it.durationMs }))
                .put("speed", prefs.books.speedOverride(book.id))
            book.progress?.let {
                row.put("position", it.positionMs).put("complete", it.isComplete)
                    .put("updated", book.lastPlayedAtMs ?: it.updatedAtMs)
                    .put("part", it.partIndex).put("offset", it.partPositionMs)
            }
            bookIds.add(book.id)
            books.put(row)
        }
        val selected = bookIds + saved.later + saved.favorites + container.listening.settings.value.profiles.keys
        val savedKeys = portable.filterKeys { it in selected }
        val data = JSONObject().put("version", 1).put("books", books).put("sources", JSONObject(savedKeys))
            .put("personal", Json.encodeToString(container.listening.settings.value.copy(queue = QueuePolicy())))
            .put("later", JSONArray(saved.later)).put("favorites", JSONArray(saved.favorites))
            .put("speed", prefs.defaultSpeed.first()).put("theme", prefs.theme.first().name)
            .put("rewind", prefs.contextRewindEnabled.first())
            .put("back", settings.backMs).put("forward", settings.forwardMs)
            .put("headset", settings.skipInsteadOfParts).put("bluetooth", settings.resumeBluetooth)
            .put("shake", shake.enabled).put("sensitivity", shake.sensitivity.name)
            .put("minutes", shake.extraMinutes).put("vibrate", shake.vibrate).put("resume", shake.resumeAfterExpiry)
            .toString().toByteArray()
        require(data.size <= STATE_LIMIT) { "Listening state exceeds the backup size limit" }
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("listening.json"))
            zip.write(data)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("records.json"))
            records.export(null, zip)
            zip.closeEntry()
        }
    }

    override suspend fun stage(input: InputStream): StagedArchive {
        val stream = input.buffered()
        stream.mark(2)
        val zip = stream.read() == 80 && stream.read() == 75
        stream.reset()
        if (!zip) return records.stage(stream)
        return ZipInputStream(stream).use { archive ->
            require(archive.nextEntry?.name == "listening.json") { "Choose a Storywire backup" }
            val bytes = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = archive.read(buffer)
                if (count < 0) break
                require(bytes.size() + count <= STATE_LIMIT) { "Backup state too large" }
                bytes.write(buffer, 0, count)
            }
            val plan = plan(JSONObject(bytes.toString("UTF-8")))
            require(archive.nextEntry?.name == "records.json") { "Missing listening records" }
            records.stage(archive).also {
                merged = null
                staged = it.id to plan
                replaceProgress = false
                restoreSettings = false
            }
        }
    }

    private suspend fun plan(data: JSONObject): RestorePlan {
        require(data.getInt("version") == 1)
        val local = container.libraryRepository.observeBooks().first()
        val byId = local.associateBy(Book::id)
        val localTitles = local.filter { it.sourceRef == null }.groupBy { it.title to it.author.orEmpty() }
        val portable = portableIds().toMutableMap()
        local.forEach { book -> book.sourceRef?.let { portableKey(it) }?.let { portable[book.id] = it } }
        val byKey = portable.entries.groupBy({ it.value }, { it.key })
        val remoteMap = mutableMapOf<String, String>()
        data.optJSONObject("sources")?.let { sources ->
            for (id in sources.keys()) {
                val target = byKey[sources.getString(id)]?.singleOrNull() ?: continue
                if (id.startsWith("source:")) remoteMap[id] = target
            }
        }
        val assigned = mutableSetOf<String>()
        val mapping = mutableMapOf<String, String>()
        val progress = mutableListOf<PlaybackProgress>()
        val speeds = mutableMapOf<String, Float>()
        val rows = data.getJSONArray("books")
        var conflicts = 0
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val id = row.getString("id")
            val parts = row.getJSONArray("parts")
            val layout = List(parts.length()) { parts.getLong(it) }
            val key = row.getString("title") to row.getString("author")
            // Never infer remote identity from a title or a provider-local item ID.
            val book = byId[id] ?: remoteMap[id]?.let(byId::get) ?: if (!id.startsWith("source:")) {
                localTitles[key]?.singleOrNull { it.parts.map { part -> part.durationMs } == layout }
            } else null
            if (book == null || book.parts.map { it.durationMs } != layout) continue
            if (!assigned.add(book.id)) continue
            require(mapping.put(id, book.id) == null)
            if (row.has("speed")) speeds[book.id] = row.speed()
            if (!row.has("position")) continue
            val position = row.getLong("position")
            val part = if (row.has("part")) row.getInt("part") else null
            val offset = if (row.has("offset")) row.getLong("offset") else null
            require(position >= 0 && (book.totalDurationMs < 0 || position <= book.totalDurationMs))
            require(part == null || part in layout.indices)
            require(offset == null || offset >= 0 && (part == null || layout[part] < 0 || offset <= layout[part]))
            if (book.progress?.hasStarted == true || book.progress?.isComplete == true) conflicts++
            progress += PlaybackProgress(book.id, position, book.totalDurationMs, row.getBoolean("complete"),
                row.getLong("updated").coerceIn(0L, System.currentTimeMillis()), part, offset)
        }
        fun ids(field: String): List<String> {
            val list = data.getJSONArray(field)
            return (0 until list.length()).mapNotNull {
                val id = list.getString(it)
                mapping[id] ?: remoteMap[id] ?: id.takeIf { raw -> raw.matches(Regex("source:[a-f0-9]{64}")) }
            }
        }
        val personal = if (data.has("personal")) {
            val restored = Json.decodeFromString<PersonalLibrary>(data.getString("personal"))
            val profiles = restored.profiles.mapNotNull { (id, profile) ->
                require(profile.rating in 0..5)
                (mapping[id] ?: remoteMap[id] ?: id.takeIf { it.matches(Regex("source:[a-f0-9]{64}")) })?.let { it to profile }
            }.toMap()
            restored.copy(profiles = profiles)
        } else null
        fun interval(field: String) = data.getLong(field).also { require(it in 1_000..300_000) }
        return RestorePlan(
            progress, speeds, SavedBooks(ids("later"), ids("favorites").toSet()), personal,
            data.speed(), ThemeMode.valueOf(data.getString("theme")), data.getBoolean("rewind"),
            TransportSettings(interval("back"), interval("forward"), data.getBoolean("headset"), data.getBoolean("bluetooth")),
            ShakeSettings(data.getBoolean("shake"), ShakeSensitivity.valueOf(data.getString("sensitivity")),
                data.getInt("minutes"), data.getBoolean("vibrate"), data.getBoolean("resume")),
            BackupPreview(mapping.size, rows.length() - mapping.size, conflicts),
        )
    }

    private fun JSONObject.speed() = getDouble("speed").toFloat().also { require(it in 0.25f..4f) }

    override suspend fun discard(stageId: String) {
        if (staged?.first == stageId) staged = null
        records.discard(stageId)
    }

    override suspend fun commit(stageId: String): ArchiveReport {
        val plan = staged?.takeIf { it.first == stageId }?.second ?: return records.commit(stageId)
        val result = merged ?: records.commit(stageId)
        if (result.conflicting > 0L) return result
        merged = result
        container.restorePositions(plan.progress, replaceProgress)
        withContext(Dispatchers.Main.immediate) {
            container.listening.merge(plan.saved)
            plan.personal?.let { incoming ->
                container.listening.update { it.restorePersonal(incoming, restoreSettings) }
            }
        }
        if (restoreSettings) {
            prefs.setDefaultSpeed(plan.speed)
            prefs.setTheme(plan.theme)
            prefs.setContextRewindEnabled(plan.rewind)
            prefs.setTransport(plan.transport)
            prefs.setShakeSettings(plan.shake)
            for ((id, speed) in plan.speeds) prefs.books.setSpeed(id, speed)
        }
        staged = null
        merged = null
        return result
    }
}
