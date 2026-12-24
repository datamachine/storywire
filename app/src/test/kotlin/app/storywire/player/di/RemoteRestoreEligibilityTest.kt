package app.storywire.player.di

import app.storywire.model.source.RemoteProvider
import app.storywire.data.remote.RemoteConnectionConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRestoreEligibilityTest {
    @Test
    fun missingCredentialsRetainCachedConnectionButOnlyThatSourceNeedsSignIn() {
        val configs = listOf(
            config("a", RemoteProvider.AUDIOBOOKSHELF),
            config("b", RemoteProvider.PLEX),
            config("c", RemoteProvider.AUDIOBOOKSHELF),
        )
        val credentials = mapOf("a" to true, "b" to true, "c" to false)

        val restored = configs.map { config ->
            config.connectionId to restoreAuthState(credentials.getValue(config.connectionId))
        }

        assertEquals(
            listOf(
                "a" to RemoteConnectionAuthState.CONNECTED,
                "b" to RemoteConnectionAuthState.CONNECTED,
                "c" to RemoteConnectionAuthState.NEEDS_SIGN_IN,
            ),
            restored,
        )
        assertEquals(3, configs.size)
        assertTrue(configs.any { it.connectionId == "c" })
    }

    @Test
    fun availableCredentialMakesAPreviouslyUnavailableSourceEligibleAgain() {
        assertEquals(
            RemoteConnectionAuthState.CONNECTED,
            restoreAuthState(true),
        )
        assertEquals(RemoteConnectionAuthState.NEEDS_SIGN_IN, restoreAuthState(false))
    }

    private fun config(id: String, provider: RemoteProvider) = RemoteConnectionConfig(
        connectionId = id,
        provider = provider,
        displayName = id,
        address = "https://$id.example/",
        username = if (provider == RemoteProvider.PLEX) null else "reader",
        userId = "user-$id",
        serverIdentity = if (provider == RemoteProvider.PLEX) "machine-$id" else null,
        credentialRef = "credential:$id",
    )
}
