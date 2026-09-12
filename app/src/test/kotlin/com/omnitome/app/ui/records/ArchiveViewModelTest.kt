package com.omnitome.app.ui.records

import android.net.Uri
import com.omnitome.data.local.records.ArchiveDocument
import com.omnitome.data.local.records.ArchiveReport
import com.omnitome.data.local.records.StagedArchive
import com.omnitome.model.Book
import com.omnitome.model.PlaybackProgress
import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.HistorySession
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.RecordsRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    private class FakeArchiveGateway(
        private val staged: StagedArchive = StagedArchive("stage-1", ArchiveReport(added = 1)),
        private val commitReport: ArchiveReport = ArchiveReport(added = 3),
    ) : ArchiveGateway {
        var commitCalls = 0
        override suspend fun export(recordBookId: String?, output: OutputStream) = Unit
        override suspend fun stage(input: InputStream): StagedArchive = staged
        override suspend fun stagedDocument(stageId: String): ArchiveDocument = ArchiveDocument()
        override suspend fun commit(stageId: String): ArchiveReport {
            commitCalls++
            return commitReport
        }
        override suspend fun resolveBookmarkConflict(stageId: String, bookmarkId: String, useImported: Boolean) = Unit
        override suspend fun discard(stageId: String) = Unit
    }

    private class FakeArchiveFileAccess : ArchiveFileAccess {
        override suspend fun openInput(uri: Uri): InputStream = ByteArrayInputStream(ByteArray(0))
        override suspend fun openOutput(uri: Uri): OutputStream = ByteArrayOutputStream()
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
