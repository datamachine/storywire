package app.storywire.player.ui.connection

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import kotlinx.coroutines.delay

/** Keeps browser ownership out of the Plex setup state machine. */
interface PlexAuthorizationLauncher {
    fun open(url: String)
    suspend fun awaitReturnOrCancellation(): Boolean
}

/** Opens the system browser and gives the authorization poller a cancellable cadence. */
class AndroidPlexAuthorizationLauncher(context: Context) : PlexAuthorizationLauncher {
    private val appContext = context.applicationContext

    override fun open(url: String) {
        // Request a Custom Tab with a visible close button on supporting browsers.
        val extras = android.os.Bundle().apply {
            putBinder("android.support.customtabs.extra.SESSION", null)
        }
        appContext.startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri())
                .putExtras(extras)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override suspend fun awaitReturnOrCancellation(): Boolean {
        delay(POLL_INTERVAL_MS)
        return true
    }

    private companion object { const val POLL_INTERVAL_MS = 1_000L }
}
