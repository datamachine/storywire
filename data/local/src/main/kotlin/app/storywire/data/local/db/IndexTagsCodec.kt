package app.storywire.data.local.db

object IndexTagsCodec {
    private const val SEPARATOR = "\u001F"

    fun encode(tags: List<String>): String = tags.joinToString(SEPARATOR)

    fun decode(encoded: String): List<String> =
        if (encoded.isEmpty()) emptyList() else encoded.split(SEPARATOR)
}
