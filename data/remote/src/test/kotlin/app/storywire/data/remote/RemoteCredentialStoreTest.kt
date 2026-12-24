package app.storywire.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteCredentialStoreTest {
    @Test
    fun `audiobookshelf credentials retain access refresh and expiry fields`() {
        val credential = AudiobookshelfCredential(TokenPair("access-secret", "refresh-secret", 1234L))

        val decoded = CredentialRecordCodec.decode(CredentialRecordCodec.encode(credential)) as AudiobookshelfCredential

        assertEquals("access-secret", decoded.tokens.accessToken)
        assertEquals("refresh-secret", decoded.tokens.refreshToken)
        assertEquals(1234L, decoded.tokens.accessTokenExpiresAtMs)
    }

    @Test
    fun `plex access token credential round trips`() {
        val credential = PlexAccessTokenCredential("plex-secret")

        val decoded = CredentialRecordCodec.decode(CredentialRecordCodec.encode(credential)) as PlexAccessTokenCredential

        assertEquals("plex-secret", decoded.accessToken)
    }

    @Test
    fun `credential representations redact secrets`() {
        val abs = AudiobookshelfCredential(TokenPair("access-secret", "refresh-secret"))
        val plex = PlexAccessTokenCredential("plex-secret")

        assertFalse(abs.toString().contains("access-secret"))
        assertFalse(abs.toString().contains("refresh-secret"))
        assertFalse(plex.toString().contains("plex-secret"))
    }

    @Test
    fun `invalid credential records fail closed`() {
        assertNull(CredentialRecordCodec.decodeOrNull(byteArrayOf(0x01)))
        assertThrows(IllegalArgumentException::class.java) {
            CredentialRecordCodec.encode(PlexAccessTokenCredential(""))
        }
    }
}
