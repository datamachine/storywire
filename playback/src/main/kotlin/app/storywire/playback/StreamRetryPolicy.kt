@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal fun streamRetryDelay(error: IOException, count: Int): Long? {
    val networkError = generateSequence<Throwable>(error) { it.cause }.take(8).firstOrNull {
        it is HttpDataSource.InvalidResponseCodeException || it is SocketException ||
            it is SocketTimeoutException || it is UnknownHostException
    } ?: return null
    if (networkError is HttpDataSource.InvalidResponseCodeException &&
        networkError.responseCode !in setOf(408, 429, 500, 502, 503, 504)
    ) return null
    return if (count > 10) C.TIME_UNSET else (count * 1000L).coerceAtMost(5_000L)
}

// Let ExoPlayer retry the same range. A seek, stop or book switch cancels the pending load.
internal class StreamRetryPolicy(private val remote: () -> Boolean) : DefaultLoadErrorHandlingPolicy(5) {
    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (remote()) 10 else super.getMinimumLoadableRetryCount(dataType)

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        if (remote()) {
            streamRetryDelay(loadErrorInfo.exception, loadErrorInfo.errorCount)?.let { return it }
            if (loadErrorInfo.errorCount > 5) return C.TIME_UNSET
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}
