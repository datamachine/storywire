package app.storywire.player.ui.records

import android.net.Uri
import app.storywire.data.local.records.ArchiveDocument
import app.storywire.data.local.records.ArchiveReport
import app.storywire.data.local.records.StagedArchive
import app.storywire.model.Book
import app.storywire.model.PlaybackProgress
import app.storywire.model.records.Bookmark
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArchiveViewModelTest {

    @Test
    fun cancelledPickerLeavesWorkflowIdle() = runTest {
        val vm = ArchiveViewModel(
            archive = FakeArchiveGateway(),
            recordsRepository = EmptyRecordsRepository(),
            fileAccess = FakeArchiveFileAccess(),
            operationScope = this,
        )

        vm.importArchive(null)

        assertEquals(ArchivePhase.IDLE, vm.uiState.value.phase)
        assertEquals(null, vm.uiState.value.stageId)
    }

    @Test
    fun stagingShowsSummaryAndCommitRunsOnceForRepeatedClicks() = runTest {
        val archive = FakeArchiveGateway(
            staged = StagedArchive("stage-1", ArchiveReport(added = 2, unchanged = 1, unmatched = 1)),
        )
        val vm = ArchiveViewModel(archive, EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))

        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()

        assertEquals(ArchivePhase.READY, vm.uiState.value.phase)
        assertEquals("stage-1", vm.uiState.value.stageId)
        assertEquals(2L, vm.uiState.value.summary.added)
        assertEquals(1L, vm.uiState.value.summary.unchanged)

        vm.commitImport()
        vm.commitImport()
        advanceUntilIdle()

        assertEquals(1, archive.commitCalls)
        assertEquals(ArchivePhase.COMPLETED, vm.uiState.value.phase)
        assertEquals(3L, vm.uiState.value.summary.added)
    }

    @Test
    fun failedCommitKeepsStageAndSurfacesConflictActions() = runTest {
        val archive = FakeArchiveGateway(
            staged = StagedArchive("stage-1", ArchiveReport(added = 1)),
            commitReport = ArchiveReport(conflicting = 1),
        )
        val vm = ArchiveViewModel(archive, EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))
        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()

        vm.commitImport()
        advanceUntilIdle()

        assertEquals(ArchivePhase.READY, vm.uiState.value.phase)
        assertEquals("stage-1", vm.uiState.value.stageId)
        assertEquals(1L, vm.uiState.value.summary.conflicting)
        assertFalse(vm.uiState.value.completed)
    }

    @Test
    fun stagedSummaryIsMarkedAsDocumentEstimateAndReimportUsesFinalMergeReport() = runTest {
        val archive = FakeArchiveGateway(commitReport = ArchiveReport(added = 0, unchanged = 3))
        val vm = ArchiveViewModel(archive, EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))

        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.summaryIsEstimate)

        vm.commitImport()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.summaryIsEstimate)
        assertEquals(3L, vm.uiState.value.summary.unchanged)

        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.summaryIsEstimate)
        assertEquals(2, archive.stageCalls)
    }

    @Test
    fun cancellationAfterStageIdAlwaysDiscardsThePrivateStage() = runTest {
        val archive = FakeArchiveGateway(cancelAfterStage = true)
        val vm = ArchiveViewModel(archive, EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))

        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()

        assertEquals(1, archive.discardCalls)
    }

    @Test
    fun commitFailureRetainsStageForRetryOrExplicitCancel() = runTest {
        val archive = FakeArchiveGateway(commitFailure = java.io.IOException("database unavailable"))
        val vm = ArchiveViewModel(archive, EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))

        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()
        vm.commitImport()
        advanceUntilIdle()

        assertEquals(ArchivePhase.READY, vm.uiState.value.phase)
        assertEquals("stage-1", vm.uiState.value.stageId)
        assertTrue(vm.uiState.value.error!!.contains("database unavailable"))

        vm.cancelImport()
        advanceUntilIdle()
        assertEquals(1, archive.discardCalls)
    }

    @Test
    fun cancelFailureRetainsStageAndSurfacesRetryAction() = runTest {
        val archive = FakeArchiveGateway(discardFailure = java.io.IOException("stage store unavailable"))
        val vm = ArchiveViewModel(archive, EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))

        vm.importArchiveInput(ByteArrayInputStream(ByteArray(0)))
        advanceUntilIdle()
        vm.cancelImport()
        advanceUntilIdle()

        assertEquals(ArchivePhase.READY, vm.uiState.value.phase)
        assertEquals("stage-1", vm.uiState.value.stageId)
        assertTrue(vm.uiState.value.error!!.contains("stage store unavailable"))
        assertTrue(vm.uiState.value.message!!.contains("retry", ignoreCase = true))
    }

    @Test
    fun failedProviderWriteDisclosesThatPartialOutputMayRemain() = runTest {
        val vm = ArchiveViewModel(FakeArchiveGateway(), EmptyRecordsRepository(), FakeArchiveFileAccess(), this, StandardTestDispatcher(testScheduler))

        vm.exportArchiveOutput(object : OutputStream() {
            override fun write(b: Int) = throw java.io.IOException("provider stopped")
        })
        advanceUntilIdle()

        assertTrue(vm.uiState.value.error!!.contains("partial", ignoreCase = true))
    }

    private class FakeArchiveGateway(
        private val staged: StagedArchive = StagedArchive("stage-1", ArchiveReport(added = 1)),
        private val commitReport: ArchiveReport = ArchiveReport(added = 3),
        private val cancelAfterStage: Boolean = false,
        private val commitFailure: Throwable? = null,
        private val discardFailure: Throwable? = null,
    ) : ArchiveGateway {
        var commitCalls = 0
        var stageCalls = 0
        var discardCalls = 0
        override suspend fun export(recordBookId: String?, output: OutputStream) { output.write(1) }
        override suspend fun stage(input: InputStream): StagedArchive {
            stageCalls++
            return staged
        }
        override suspend fun stagedDocument(stageId: String): ArchiveDocument {
            if (cancelAfterStage) throw CancellationException("test cancellation")
            return ArchiveDocument()
        }
        override suspend fun commit(stageId: String): ArchiveReport {
            commitCalls++
            commitFailure?.let { throw it }
            return commitReport
        }
        override suspend fun resolveBookmarkConflict(stageId: String, bookmarkId: String, useImported: Boolean) = Unit
        override suspend fun discard(stageId: String) {
            if (cancelAfterStage) currentCoroutineContext().ensureActive()
            discardCalls++
            discardFailure?.let { throw it }
        }

    }

    private class FakeArchiveFileAccess(private val outputFailure: Throwable? = null) : ArchiveFileAccess {
        override suspend fun openInput(uri: Uri): InputStream = ByteArrayInputStream(ByteArray(0))
        override suspend fun openOutput(uri: Uri): OutputStream = outputFailure?.let { failure ->
            object : OutputStream() {
                override fun write(b: Int) = throw failure
            }
        } ?: ByteArrayOutputStream()
    }

    private class EmptyRecordsRepository : RecordsRepository {
        override suspend fun attach(book: Book): RecordBook = error("unused")
        override suspend fun putBookmark(bookmark: Bookmark): Bookmark = error("unused")
        override suspend fun deleteBookmark(id: String): Bookmark? = null
        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> = emptyFlow()
        override suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession> = emptyList()
        override suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent> = emptyList()
        override suspend fun beginSession(session: HistorySession): Long = 0L
        override suspend fun append(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean = true
        override suspend fun finish(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean = true
        override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) = Unit
        override suspend fun interruptOpenSessions(atMs: Long) = Unit
        override suspend fun clearHistory(recordBookId: String): Long = 0L
        override suspend fun detach(catalogBookIds: Set<String>) = Unit
        override suspend fun retainedBooks(): List<RecordBook> = emptyList()
        override suspend fun deleteRecords(recordBookId: String) = Unit
    }
}
