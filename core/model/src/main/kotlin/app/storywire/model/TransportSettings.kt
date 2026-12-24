package app.storywire.model

data class TransportSettings(
    val backMs: Long = 30_000L,
    val forwardMs: Long = 30_000L,
    val skipInsteadOfParts: Boolean = false,
    val resumeBluetooth: Boolean = false,
)
