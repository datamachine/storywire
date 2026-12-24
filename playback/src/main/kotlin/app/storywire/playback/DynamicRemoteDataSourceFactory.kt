@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException

/**
 * Defers remote data-source construction until a player source is actually created.
 *
 * [androidx.media3.datasource.DefaultDataSource.Factory] creates its base data source eagerly,
 * while local `content://` and file URIs are selected by the outer data source and never use this
 * base. Returning an unconfigured base keeps local SAF playback independent of remote accounts;
 * an unsupported/remote URI still gets the same actionable error when it is opened.
 */
internal class DynamicRemoteDataSourceFactory(
    private val currentSessionFactory: () -> DataSource.Factory?,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        currentSessionFactory()?.createDataSource() ?: UnconfiguredRemoteDataSource()
}

private class UnconfiguredRemoteDataSource : DataSource {
    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long =
        throw IOException("Remote playback is not configured")

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        throw IOException("Remote playback is not configured")

    override fun getUri(): Uri? = null

    override fun close() = Unit
}
