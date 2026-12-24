package app.storywire.data.local.db

import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ResourceCodecTest {
    private val ref = SourcePartRef(
        SourceBookRef(SourceAccount("connection-1", "user-1"), "library-1", "item-1"),
        "audio-1",
    )

    @Test
    fun `source resource persists identity without headers or credentials`() {
        val columns = ResourceCodec.toColumns(PlaybackResource.Source(ref))

        assertEquals(ResourceCodec.KIND_SOURCE, columns.kind)
        assertNull(columns.headersJson)
        assertFalse(columns.uri.contains("Authorization", ignoreCase = true))
        assertEquals(ref, (ResourceCodec.fromColumns(columns.kind, columns.uri, columns.headersJson) as PlaybackResource.Source).ref)
    }

    @Test
    fun `legacy authenticated remote rows fail closed`() {
        assertThrows(IllegalArgumentException::class.java) {
            ResourceCodec.fromColumns(ResourceCodec.KIND_REMOTE_LEGACY, "https://server/audio", "{\"Authorization\":\"secret\"}")
        }
    }
}
