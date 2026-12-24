package app.storywire.data.remote

import app.storywire.model.source.RemoteProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerAddressTest {
    @Test
    fun `host without scheme defaults to https and preserves path prefix`() {
        val address = ServerAddress.parse("books.example/abs")

        assertEquals("https://books.example/abs/", address.baseUrl)
        assertFalse(address.isCleartext)
    }

    @Test
    fun `encoded path prefix is preserved without widening the boundary`() {
        val address = ServerAddress.parse("https://books.example/books%20library")

        assertEquals("https://books.example/books%20library/", address.baseUrl)
        assertTrue(address.allows("https://books.example/books%20library/item"))
        assertFalse(address.allows("https://books.example/books%20library-other/item"))
    }

    @Test
    fun `explicit port and ipv6 host are preserved`() {
        val address = ServerAddress.parse("http://[fd00::10]:13378")

        assertEquals("http://[fd00::10]:13378/", address.baseUrl)
        assertEquals(13378, address.port)
        assertTrue(address.isCleartext)
    }

    @Test
    fun `userinfo is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            ServerAddress.parse("https://user:pass@books.example/")
        }
    }

    @Test
    fun `query and fragment are rejected from configured address`() {
        assertThrows(IllegalArgumentException::class.java) {
            ServerAddress.parse("https://books.example/?token=secret")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ServerAddress.parse("https://books.example/#fragment")
        }
    }

    @Test
    fun `allowed urls must stay on configured origin and path prefix`() {
        val address = ServerAddress.parse("https://books.example/abs/")

        assertTrue(address.allows("https://books.example/abs/items/123"))
        assertTrue(address.allows("https://books.example/abs/items/123?download=1"))
        assertFalse(address.allows("https://evil.example/abs/items/123"))
        assertFalse(address.allows("https://books.example/admin"))
        assertFalse(address.allows("https://books.example/abs-other/items/123"))
    }

    @Test
    fun `unsafe traversal and scheme relative urls are rejected`() {
        val address = ServerAddress.parse("https://books.example/abs/")

        assertFalse(address.allows("https://books.example/abs/../admin"))
        assertFalse(address.allows("//books.example/abs/items/123"))
        assertFalse(address.allows("http://books.example/abs/items/123"))
    }

    @Test
    fun `server relative media route is resolved under configured prefix`() {
        val address = ServerAddress.parse("https://books.example/abs")

        assertEquals(
            "https://books.example/abs/api/items/item/file/audio",
            address.resolveServerPath("/api/items/item/file/audio"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            address.resolveServerPath("https://evil.example/audio")
        }
    }

    @Test
    fun `cleartext requires explicit acknowledgement`() {
        val address = ServerAddress.parse("http://books.example")

        assertThrows(IllegalArgumentException::class.java) {
            address.requireCleartextAcknowledgement(false)
        }
        address.requireCleartextAcknowledgement(true)
    }

    @Test
    fun `connection configuration persists a normalized endpoint string for runtime parsing`() {
        val configuration = RemoteConnectionConfig(
            connectionId = "connection-1",
            provider = RemoteProvider.PLEX,
            displayName = "Plex",
            address = ServerAddress.parse("https://plex.example/library").baseUrl,
            username = "reader",
            userId = "user-1",
            serverIdentity = "machine-id",
            credentialRef = "credential:connection-1",
        )

        assertEquals("https://plex.example/library/", ServerAddress.parse(configuration.address).baseUrl)
    }
}
