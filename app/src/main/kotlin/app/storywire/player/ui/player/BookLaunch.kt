package app.storywire.player.ui.player

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class LaunchStatus { IDLE, OPENING, READY, FAILED }

internal class BookLaunch(private val scope: CoroutineScope) {
    private var pending: Job? = null
    private val status = MutableStateFlow(LaunchStatus.IDLE)
    val state = status.asStateFlow()

    fun start(load: suspend () -> Unit) {
        if (!status.compareAndSet(LaunchStatus.IDLE, LaunchStatus.OPENING)) return
        pending = scope.launch {
            try {
                load()
                ensureActive()
                status.value = LaunchStatus.READY
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                status.value = LaunchStatus.FAILED
            }
        }.also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    status.compareAndSet(LaunchStatus.OPENING, LaunchStatus.IDLE)
                }
            }
        }
    }

    fun cancel() { pending?.cancel() }

    fun dismiss() { status.value = LaunchStatus.IDLE }
}

@Composable
internal fun BookLaunchFeedback(request: BookLaunch, onReady: () -> Unit) {
    val status by request.state.collectAsStateWithLifecycle()
    when (status) {
        LaunchStatus.IDLE -> Unit
        LaunchStatus.OPENING -> AlertDialog(
            onDismissRequest = request::cancel,
            title = { Text("Opening audiobook…") },
            text = { CircularProgressIndicator() },
            confirmButton = { TextButton(onClick = request::cancel) { Text("Cancel") } },
        )
        LaunchStatus.READY -> LaunchedEffect(request) {
            request.dismiss()
            onReady()
        }
        LaunchStatus.FAILED -> AlertDialog(
            onDismissRequest = request::dismiss,
            title = { Text("Couldn’t open this book") },
            text = { Text("Check your connection or make sure the audio files are available, then try again.") },
            confirmButton = { TextButton(onClick = request::dismiss) { Text("Close") } },
        )
    }
}
