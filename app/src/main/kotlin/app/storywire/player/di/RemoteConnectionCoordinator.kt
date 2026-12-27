package app.storywire.player.di

import app.storywire.data.remote.NotAuthenticatedException
import app.storywire.data.remote.RemoteHttpException
import app.storywire.data.remote.RemoteProtocolException
import app.storywire.data.remote.RemoteSecurityException
import app.storywire.data.remote.RemoteUnsupportedPlaybackException
import java.io.IOException
import javax.net.ssl.SSLException

internal class PlexAddressUnavailable : Exception()

/** User-safe messages shared by independently managed remote connections. */
internal fun remoteConnectionErrorMessage(error: Throwable?): String = when (error) {
    is PlexAddressUnavailable -> "Couldn’t reach the saved Plex address. Tap Add Plex and select the same server to update its addresses."
    is NotAuthenticatedException -> "We couldn't sign you in. Check your username and password."
    is RemoteHttpException -> when (error.statusCode) {
        401, 403 -> "We couldn't sign you in. Check your username and password."
        404 -> "The server was found, but its remote API could not be reached. Check the address."
        else -> "The remote server returned an error. Check the server and try again."
    }
    is RemoteSecurityException -> "We couldn't establish a trusted secure connection to this server."
    is RemoteUnsupportedPlaybackException -> "This server does not support the required media connection."
    is RemoteProtocolException -> "The server responded unexpectedly. Check the address and whether it uses https:// or http://."
    is SSLException -> "We couldn't establish an HTTPS connection. If this server uses plain HTTP, enter an http:// address and confirm the warning."
    is IllegalArgumentException -> "Check the server address and try again."
    is IOException -> "We couldn't reach the server. Check the address and your network connection."
    null -> "We couldn't connect to the server. Try again."
    else -> "We couldn't connect to the server. Check the details and try again."
}

internal fun Throwable.safeMessage(): String = remoteConnectionErrorMessage(this)
