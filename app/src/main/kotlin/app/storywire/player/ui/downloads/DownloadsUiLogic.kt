package app.storywire.player.ui.downloads

import app.storywire.model.OfflineDownloadState

fun downloadAction(state: OfflineDownloadState?): String = when (state) {
    null -> "Download"
    OfflineDownloadState.QUEUED -> "Cancel download"
    OfflineDownloadState.WAITING_FOR_WIFI -> "Cancel download"
    OfflineDownloadState.DOWNLOADING -> "Pause download"
    OfflineDownloadState.PAUSED -> "Resume download"
    OfflineDownloadState.NEEDS_SIGN_IN -> "Sign in to continue download"
    OfflineDownloadState.FAILED -> "Retry download"
    OfflineDownloadState.VERIFYING -> "Checking download…"
    OfflineDownloadState.DOWNLOADED -> "Available offline"
    OfflineDownloadState.REMOVING -> "Removing download…"
}

fun downloadStatus(state: OfflineDownloadState, errorMessage: String?): String = when (state) {
    OfflineDownloadState.QUEUED -> "Queued"
    OfflineDownloadState.WAITING_FOR_WIFI -> "Waiting for Wi-Fi"
    OfflineDownloadState.DOWNLOADING -> "Downloading"
    OfflineDownloadState.PAUSED -> "Download paused"
    OfflineDownloadState.NEEDS_SIGN_IN -> errorMessage ?: "Sign in required to download"
    OfflineDownloadState.FAILED -> errorMessage ?: "Download failed"
    OfflineDownloadState.VERIFYING -> "Checking download"
    OfflineDownloadState.DOWNLOADED -> "Available offline"
    OfflineDownloadState.REMOVING -> "Removing download"
}

fun downloadStorageSummary(offlineBytes: Long, partialDownloads: Int, availableBytes: Long): String {
    val partialLabel = if (partialDownloads == 1) "1 partial download" else "$partialDownloads partial downloads"
    return "${formatOfflineBytes(offlineBytes)} stored · $partialLabel · ${formatOfflineBytes(availableBytes)} available"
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
