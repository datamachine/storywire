package app.storywire.player.ui.records

import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackResource
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.RecordBook
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordLinkViewModelTest {

    @Test
    fun linkStaysDisabledUntilEveryPartIsExplicitlyMapped() = runTest {
        val source = record("record-1", "Old title", listOf("source-a", "source-b"))
        val target = book("catalog-1", "New title", listOf("target-a", "target-b"))
        val calls = AtomicInteger()
        val vm = RecordLinkViewModel(source, listOf(target), { _, _, _ -> calls.incrementAndGet(); Result.success(Unit) }, this, StandardTestDispatcher(testScheduler))

        vm.selectTarget(target.id)
        vm.setPartMapping("source-a", "target-a")
        assertFalse(vm.uiState.value.canLink)

        vm.setPartMapping("source-b", "target-b")
        assertTrue(vm.uiState.value.canLink)
        vm.link()
        advanceUntilIdle()

        assertEquals(1, calls.get())
        assertTrue(vm.uiState.value.linked)
    }

    @Test
    fun duplicateTargetMappingShowsValidationErrorAndNeverLinks() = runTest {
        val source = record("record-1", "Title", listOf("source-a", "source-b"))
        val target = book("catalog-1", "Title", listOf("target-a"))
        val calls = AtomicInteger()
        val vm = RecordLinkViewModel(source, listOf(target), { _, _, _ -> calls.incrementAndGet(); Result.success(Unit) }, this, StandardTestDispatcher(testScheduler))

        vm.selectTarget(target.id)
        vm.setPartMapping("source-a", "target-a")
        vm.setPartMapping("source-b", "target-a")
        vm.link()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.canLink)
        assertTrue(vm.uiState.value.validationError!!.contains("more than once"))
        assertEquals(0, calls.get())
    }

    private fun record(id: String, title: String, partIds: List<String>) = RecordBook(
        id = id,
        catalogBookId = null,
        title = title,
        author = "Author",
        layout = MediaLayout.fromParts(partIds.map { LayoutPart(it, 60_000L) }),
    )

    private fun book(id: String, title: String, partIds: List<String>) = Book(
        id = id,
        title = title,
        author = "Author",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 120_000L,
        parts = partIds.mapIndexed { index, partId ->
            BookPart(
                partId,
                partId,
                index,
                60_000L,
                PlaybackResource.Source(
                    SourcePartRef(
                        SourceBookRef(SourceAccount("test", "user"), "library", id),
                        partId,
                    ),
                ),
            )
        },
        chapters = emptyList(),
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )
}
