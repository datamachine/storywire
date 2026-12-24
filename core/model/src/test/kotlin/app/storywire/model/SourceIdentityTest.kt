package app.storywire.model

import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourcePartRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceIdentityTest {
    private val account = SourceAccount(connectionId = "connection-a", userId = "user-a")

    @Test
    fun `same source coordinates produce stable identity`() {
        val first = SourceBookRef(account, libraryId = "library-1", itemId = "item-1")
        val second = SourceBookRef(account, libraryId = "library-1", itemId = "item-1")

        assertEquals(SourceIdentity.bookId(first), SourceIdentity.bookId(second))
        assertTrue(SourceIdentity.bookId(first).startsWith("source:"))
    }

    @Test
    fun `same server item id cannot collide across accounts`() {
        val first = SourceBookRef(account, libraryId = "library-1", itemId = "item-1")
        val second = first.copy(account = SourceAccount("connection-b", "user-b"))

        assertNotEquals(SourceIdentity.bookId(first), SourceIdentity.bookId(second))
    }

    @Test
    fun `identical item and audio file ids stay distinct across libraries on one account`() {
        val first = SourceBookRef(account, libraryId = "library-1", itemId = "item-1")
        val second = first.copy(libraryId = "library-2")

        assertNotEquals(SourceIdentity.bookId(first), SourceIdentity.bookId(second))
        assertNotEquals(
            SourceIdentity.partId(SourcePartRef(first, audioFileId = "file-1")),
            SourceIdentity.partId(SourcePartRef(second, audioFileId = "file-1")),
        )
    }

    @Test
    fun `part identity includes stable audio file coordinate but no endpoint`() {
        val ref = SourcePartRef(
            book = SourceBookRef(account, "library-1", "item-1"),
            audioFileId = "audio-file-1",
        )

        assertEquals(SourceIdentity.bookId(ref.book), SourceIdentity.bookId(ref.book))
        assertEquals(
            SourceIdentity.partId(ref),
            SourceIdentity.partId(ref.copy(audioFileId = "audio-file-1")),
        )
        assertNotEquals(
            SourceIdentity.partId(ref),
            SourceIdentity.partId(ref.copy(audioFileId = "audio-file-2")),
        )
    }
}
