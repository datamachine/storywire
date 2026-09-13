package com.omnitome.data.remote

import com.omnitome.model.source.SourceAccount
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AudiobookshelfSourceTest {
    private val account = SourceAccount("connection-source", "user-source")

    @Test
    fun `source facade uses authenticated paginated endpoint`() = runBlocking {
        val transport = FixtureTransport(resource("library-page-1.json"))
        val source = AudiobookshelfSource(TokenCoordinator(transport, Store()), account)

        val page = source.books("synthetic-library-001", 0)

        assertEquals(listOf("libraries", "synthetic-library-001", "items"), transport.lastRequest?.path)
        assertEquals("100", transport.lastRequest?.query?.get("limit"))
        assertEquals(1, page.nextPage)
    }

    @Test
    fun sourceFacadeRejectsABookFromAnotherAccount() = runBlocking {
        val source = AudiobookshelfSource(
            TokenCoordinator(FixtureTransport("{}"), Store()),
            account,
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                source.book(
                    com.omnitome.model.source.SourceBookRef(
                        SourceAccount("other-connection", "other-user"),
                        "library",
                        "item",
                    ),
                )
            }
        }
        Unit
    }

    private class Store : TokenStore {
        private var pair: TokenPair? = TokenPair("access", "refresh")
        override suspend fun read(): TokenPair? = pair
        override suspend fun write(pair: TokenPair) { this.pair = pair }
        override suspend fun clear() { pair = null }
    }

    private class FixtureTransport(private val page: String) : RemoteAuthTransport {
        var lastRequest: RemoteRequest? = null
        override suspend fun login(username: String, password: String): AuthenticatedSession = error("unused")
        override suspend fun refresh(refreshToken: String): TokenPair = TokenPair("access", "refresh")
        override suspend fun logout(refreshToken: String) = Unit
        override suspend fun execute(request: RemoteRequest, accessToken: String): RemoteResponse {
            lastRequest = request
            return RemoteResponse(200, page)
        }
    }

    private fun resource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("audiobookshelf/$name")).readText()
}
