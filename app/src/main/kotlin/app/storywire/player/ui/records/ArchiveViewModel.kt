package app.storywire.player.ui.records

import android.content.ContentResolver
import app.storywire.player.backup.ListeningBackup
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.data.local.records.ArchiveDocument
import app.storywire.data.local.records.ArchiveReport
import app.storywire.data.local.records.RecordsArchive
import app.storywire.data.local.records.StagedArchive
import app.storywire.model.records.Bookmark
import app.storywire.model.records.RecordsRepository
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Small app-side seam around the reviewed local archive API. */
interface ArchiveGateway {
    suspend fun export(recordBookId: String?, output: OutputStream)
    suspend fun stage(input: InputStream): StagedArchive
    suspend fun stagedDocument(stageId: String): ArchiveDocument?
    suspend fun commit(stageId: String): ArchiveReport
    suspend fun resolveBookmarkConflict(stageId: String, bookmarkId: String, useImported: Boolean)
    suspend fun discard(stageId: String)
}

/** Adapter kept in the app boundary so screens do not depend on Room or DAO types. */
class RecordsArchiveGateway(private val archive: RecordsArchive) : ArchiveGateway {
    override suspend fun export(recordBookId: String?, output: OutputStream) = archive.export(recordBookId, output)
    override suspend fun stage(input: InputStream): StagedArchive = archive.stage(input)
    override suspend fun stagedDocument(stageId: String): ArchiveDocument? = archive.stagedDocument(stageId)
    override suspend fun commit(stageId: String): ArchiveReport = archive.commit(stageId)
    override suspend fun resolveBookmarkConflict(stageId: String, bookmarkId: String, useImported: Boolean) =
        archive.resolveBookmarkConflict(stageId, bookmarkId, useImported)
    override suspend fun discard(stageId: String) = archive.discard(stageId)
}

interface ArchiveFileAccess {
    suspend fun openInput(uri: Uri): InputStream
    suspend fun openOutput(uri: Uri): OutputStream
}

class ContentResolverArchiveFileAccess(private val resolver: ContentResolver) : ArchiveFileAccess {
    override suspend fun openInput(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw IOException("Unable to read selected archive")

    override suspend fun openOutput(uri: Uri): OutputStream =
        resolver.openOutputStream(uri) ?: throw IOException("Unable to write selected archive")
}

enum class ArchivePhase { IDLE, EXPORTING, IMPORTING, READY, COMMITTING, COMPLETED, ERROR }

data class ArchiveBookmarkConflict(
    val id: String,
    val localTitle: String?,
    val importedTitle: String?,
    val localNote: String?,
    val importedNote: String?,
)

data class ArchiveUiState(
    val phase: ArchivePhase = ArchivePhase.IDLE,
    val stageId: String? = null,
    val summary: ArchiveReport = ArchiveReport(),
    val conflicts: List<ArchiveBookmarkConflict> = emptyList(),
    val summaryIsEstimate: Boolean = false,
    val completed: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

/**
 * Owns picker-result workflows while the navigation entry remains alive. A stage is retained in
 * this ViewModel across rotation and is never committed twice for one click sequence.
 */
class ArchiveViewModel(
    private val archive: ArchiveGateway,
    private val recordsRepository: RecordsRepository,
    private val fileAccess: ArchiveFileAccess,
    private val operationScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val scope: CoroutineScope get() = operationScope ?: viewModelScope

    private val _uiState = kotlinx.coroutines.flow.MutableStateFlow(ArchiveUiState())
    val uiState = _uiState
    val ui = uiState

    private val operationGuard = Any()
    private var operationInFlight = false

    internal val backup get() = archive as? ListeningBackup

    fun exportBackup(uri: Uri?) {
        if (uri != null) exportArchiveOutput({ fileAccess.openOutput(uri) }, null, full = true)
    }

    fun exportArchive(uri: Uri?, recordBookId: String? = null) {
        if (uri == null) return
        exportArchiveOutput({ fileAccess.openOutput(uri) }, recordBookId)
    }

    /** JVM-testable form of provider export; production callers use [exportArchive]. */
    internal fun exportArchiveOutput(output: OutputStream, recordBookId: String? = null) {
        exportArchiveOutput({ output }, recordBookId)
    }

    private fun exportArchiveOutput(openOutput: suspend () -> OutputStream, recordBookId: String?, full: Boolean = false) {
        if (!beginOperation()) return
        _uiState.value = ArchiveUiState(phase = ArchivePhase.EXPORTING)
        scope.launch(ioDispatcher) {
            try {
                openOutput().use { output ->
                    if (full) requireNotNull(backup).write(output) else archive.export(recordBookId, output)
                }
                _uiState.update {
                    it.copy(
                        phase = ArchivePhase.COMPLETED,
                        completed = true,
                        message = if (full) "Backup saved" else if (recordBookId == null) "All records exported" else "Record exported",
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        phase = ArchivePhase.ERROR,
                        completed = false,
                        error = "${failure.message ?: "Could not export records"}. A partial output may remain with the document provider.",
                    )
                }
            } finally {
                endOperation()
            }
        }
    }

    fun importArchive(uri: Uri?) {
        if (uri == null) return
        importArchiveInput { fileAccess.openInput(uri) }
    }

    /** JVM-testable form of picker import; production callers use [importArchive]. */
    internal fun importArchiveInput(input: InputStream) {
        importArchiveInput { input }
    }

    private fun importArchiveInput(openInput: suspend () -> InputStream) {
        if (!beginOperation()) return
        _uiState.update { it.copy(phase = ArchivePhase.IMPORTING, error = null, completed = false) }
        scope.launch(ioDispatcher) {
            var stagedId: String? = null
            try {
                val staged = openInput().use { input -> archive.stage(input) }
                stagedId = staged.id
                val document = archive.stagedDocument(staged.id)
                    ?: throw IllegalStateException("Imported archive is no longer available")
                val conflicts = findEditableConflicts(document)
                _uiState.update {
                    it.copy(
                        phase = ArchivePhase.READY,
                        stageId = staged.id,
                        summary = staged.report.copy(conflicting = maxOf(staged.report.conflicting, conflicts.size.toLong())),
                        conflicts = conflicts,
                        summaryIsEstimate = true,
                        completed = false,
                        message = "Archive staged for review",
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                stagedId?.let { id -> withContext(NonCancellable) { runCatching { archive.discard(id) } } }
                throw cancelled
            } catch (failure: Throwable) {
                stagedId?.let { id -> withContext(NonCancellable) { runCatching { archive.discard(id) } } }
                _uiState.update { it.copy(phase = ArchivePhase.ERROR, stageId = null, completed = false, error = failure.message ?: "Could not import records") }
            } finally {
                endOperation()
            }
        }
    }

    fun commitImport() {
        val stageId = _uiState.value.stageId ?: return
        if (!beginOperation()) return
        _uiState.update { it.copy(phase = ArchivePhase.COMMITTING, error = null, completed = false) }
        scope.launch(ioDispatcher) {
            try {
                val report = archive.commit(stageId)
                if (report.conflicting > 0L) {
                    val conflicts = archive.stagedDocument(stageId)?.let { document ->
                        findEditableConflicts(document)
                    }.orEmpty()
                    _uiState.update {
                        it.copy(
                            phase = ArchivePhase.READY,
                            summary = report.copy(conflicting = maxOf(report.conflicting, conflicts.size.toLong())),
                            conflicts = conflicts,
                            summaryIsEstimate = false,
                            completed = false,
                            message = "Review conflicts before applying this archive",
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            phase = ArchivePhase.COMPLETED,
                            stageId = null,
                            summary = report,
                            conflicts = emptyList(),
                            summaryIsEstimate = false,
                            completed = true,
                            message = "Records imported",
                            error = null,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        phase = ArchivePhase.READY,
                        completed = false,
                        error = failure.message ?: "Could not apply archive",
                        message = "Import remains staged; retry or cancel it.",
                    )
                }
            } finally {
                endOperation()
            }
        }
    }

    fun resolveBookmarkConflict(bookmarkId: String, useImported: Boolean) {
        val stageId = _uiState.value.stageId ?: return
        if (!beginOperation()) return
        scope.launch(ioDispatcher) {
            try {
                archive.resolveBookmarkConflict(stageId, bookmarkId, useImported)
                _uiState.update { state ->
                    state.copy(
                        conflicts = state.conflicts.filterNot { it.id == bookmarkId },
                        summary = state.summary.copy(conflicting = maxOf(0L, state.summary.conflicting - 1L)),
                        message = if (useImported) "Imported bookmark selected" else "Local bookmark kept",
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                _uiState.update { it.copy(error = failure.message ?: "Could not resolve bookmark conflict") }
            } finally {
                endOperation()
            }
        }
    }

    fun cancelImport() {
        val stageId = _uiState.value.stageId ?: run {
            _uiState.update { it.copy(phase = ArchivePhase.IDLE, message = null, error = null) }
            return
        }
        if (!beginOperation()) return
        scope.launch(ioDispatcher) {
            try {
                withContext(NonCancellable) { archive.discard(stageId) }
                _uiState.update { current -> if (current.stageId == stageId) ArchiveUiState() else current }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        phase = ArchivePhase.READY,
                        stageId = stageId,
                        completed = false,
                        error = failure.message ?: "Could not cancel staged import",
                        message = "Import remains staged; retry or cancel it.",
                    )
                }
            } finally {
                endOperation()
            }
        }
    }

    private fun beginOperation(): Boolean = synchronized(operationGuard) {
        if (operationInFlight) return false
        operationInFlight = true
        true
    }

    private fun endOperation() = synchronized(operationGuard) { operationInFlight = false }

    private suspend fun findEditableConflicts(document: ArchiveDocument): List<ArchiveBookmarkConflict> {
        val localByRecord = document.bookmarks
            .groupBy { it.position.recordBookId }
            .mapValues { (_, imported) ->
                val recordBookId = imported.first().position.recordBookId
                recordsRepository.bookmarks(recordBookId).firstOrNull().orEmpty().associateBy(Bookmark::id)
            }
        return document.bookmarks.mapNotNull { imported ->
            val local = localByRecord[imported.position.recordBookId]?.get(imported.id) ?: return@mapNotNull null
            if (local.position != imported.position.toSavedPosition() || local.title == imported.title && local.note == imported.note) {
                null
            } else {
                ArchiveBookmarkConflict(imported.id, local.title, imported.title, local.note, imported.note)
            }
        }
    }
}

private fun app.storywire.data.local.records.ArchivePosition.toSavedPosition() =
    app.storywire.model.records.SavedPosition(recordBookId, partId, offsetMs, wholeBookMs, layoutRevision)
