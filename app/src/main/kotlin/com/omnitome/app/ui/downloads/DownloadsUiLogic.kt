package com.omnitome.app.ui.downloads

import com.omnitome.model.OfflineDownloadState

fun downloadAction(state: OfflineDownloadState?): String = when (state) {
    null -> "Download"
    OfflineDownloadState.QUEUED -> "Queued"
    OfflineDownloadState.WAITING_FOR_WIFI -> "Waiting for Wi-Fi"
    OfflineDownloadState.DOWNLOADING -> "Pause"
    OfflineDownloadState.PAUSED -> "Resume"
    OfflineDownloadState.NEEDS_SIGN_IN, OfflineDownloadState.FAILED -> "Retry"
    OfflineDownloadState.VERIFYING -> "Verifying…"
    OfflineDownloadState.DOWNLOADED -> "Play offline"
    OfflineDownloadState.REMOVING -> "Removing…"
}

fun formatOfflineBytes(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L).toDouble()
    return when {
        value >= 1_073_741_824.0 -> "%.1f GB".format(value / 1_073_741_824.0)
        value >= 1_048_576.0 -> "%.1f MB".format(value / 1_048_576.0)
        value >= 1024.0 -> "%.1f KB".format(value / 1024.0)
        else -> "${bytes.coerceAtLeast(0L)} B"
    }
}
