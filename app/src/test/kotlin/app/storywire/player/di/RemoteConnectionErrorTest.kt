package app.storywire.player.di

import app.storywire.data.remote.NotAuthenticatedException
import app.storywire.data.remote.RemoteHttpException
import app.storywire.data.remote.RemoteSecurityException
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteConnectionErrorTest {
    @Test
    fun authenticationErrorsExplainCredentialRecovery() {
        assertEquals(
            "We couldn't sign you in. Check your username and password.",
            remoteConnectionErrorMessage(NotAuthenticatedException()),
        )
        assertEquals(
            "We couldn't sign you in. Check your username and password.",
            remoteConnectionErrorMessage(RemoteHttpException(401, "/login")),
        )
    }

    @Test
    fun networkAndSecurityErrorsExplainTheNextStep() {
        assertEquals(
            "We couldn't reach the server. Check the address and your network connection.",
            remoteConnectionErrorMessage(IOException("socket closed")),
        )
        assertEquals(
            "We couldn't establish a trusted secure connection to this server.",
            remoteConnectionErrorMessage(RemoteSecurityException("certificate")),
        )
    }

    @Test
    fun tlsMismatchExplainsHowToUseAPlainHttpServer() {
        assertEquals(
            "We couldn't establish an HTTPS connection. If this server uses plain HTTP, enter an http:// address and confirm the warning.",
            remoteConnectionErrorMessage(SSLHandshakeException("wrong version number")),
        )
    }

    @Test
    fun invalidAddressDoesNotExposeTechnicalDetails() {
        assertEquals(
            "Check the server address and try again.",
            remoteConnectionErrorMessage(IllegalArgumentException("bad URI: secret")),
        )
    }
}
