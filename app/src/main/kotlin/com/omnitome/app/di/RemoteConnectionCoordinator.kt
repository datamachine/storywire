package com.omnitome.app.di

import com.omnitome.data.remote.NotAuthenticatedException
import com.omnitome.data.remote.RemoteHttpException
import com.omnitome.data.remote.RemoteSecurityException
import com.omnitome.data.remote.RemoteUnsupportedPlaybackException
import java.io.IOException

/** User-safe messages shared by independently managed remote connections. */
internal fun remoteConnectionErrorMessage(error: Throwable?): String = when (error) {
    is NotAuthenticatedException -> "We couldn't sign you in. Check your username and password."
    is RemoteHttpException -> when (error.statusCode) {
        401, 403 -> "We couldn't sign you in. Check your username and password."
        404 -> "The server was found, but Audiobookshelf could not find its API. Check the address."
        else -> "Audiobookshelf returned an error. Check the server and try again."
    }
    is RemoteSecurityException -> "We couldn't establish a trusted secure connection to this server."
    is RemoteUnsupportedPlaybackException -> "This server does not support the required audiobook connection."
    is IllegalArgumentException -> "Check the server address and try again."
    is IOException -> "We couldn't reach the server. Check the address and your network connection."
    null -> "We couldn't connect to the server. Try again."
    else -> "We couldn't connect to the server. Check the details and try again."
}

internal fun Throwable.safeMessage(): String = remoteConnectionErrorMessage(this)
