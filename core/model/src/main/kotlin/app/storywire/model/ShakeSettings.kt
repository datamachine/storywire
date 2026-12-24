package app.storywire.model

enum class ShakeSensitivity(val thresholdMs2: Float) {
    LOW(8f), MEDIUM(5f), HIGH(2.5f),
}

@kotlinx.serialization.Serializable
data class ShakeSettings(
    val enabled: Boolean = false,
    val sensitivity: ShakeSensitivity = ShakeSensitivity.MEDIUM,
    val extraMinutes: Int = 0,
    val vibrate: Boolean = false,
    val resumeAfterExpiry: Boolean = false,
) {
    init {
        require(extraMinutes in extensions)
    }

    companion object {
        val extensions = listOf(0, 5, 10, 15)
    }
}
