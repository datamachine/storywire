package app.storywire.data.remote

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Validated origin and path boundary for one Audiobookshelf server.
 *
 * The value is deliberately independent of authentication. Tokens must be
 * supplied by the request layer and never become part of this object or a
 * playback URI.
 */
class ServerAddress private constructor(
    val baseUrl: String,
    val scheme: String,
    val host: String,
    val port: Int,
    val pathPrefix: String,
) {
    val isCleartext: Boolean
        get() = scheme == HTTP_SCHEME

    /**
     * Verifies that a server-provided or redirect URL stays within this
     * configured origin and path prefix.
     */
    fun allows(url: String): Boolean {
        val candidate = parseUriOrNull(url) ?: return false
        if (candidate.isOpaque || candidate.userInfo != null) return false
        if (candidate.scheme == null || candidate.host == null) return false
        if (!candidate.scheme.equals(scheme, ignoreCase = true)) return false
        if (!candidate.host.equals(host, ignoreCase = true)) return false
        if (effectivePort(candidate.scheme, candidate.port) != effectivePort(scheme, port)) {
            return false
        }

        // A URI containing encoded separators or dot segments must not be
        // reinterpreted by a later HTTP client into a path outside the prefix.
        val rawPath = candidate.rawPath
        if (rawPath == null || rawPath.contains('\u0000')) return false
        if (rawPath.contains("%2f", ignoreCase = true) ||
            rawPath.contains("%5c", ignoreCase = true) ||
            rawPath.contains("%2e", ignoreCase = true)
        ) {
            return false
        }

        val normalizedPath = candidate.normalize().rawPath
        if (normalizedPath != rawPath) return false
        return pathIsWithinPrefix(normalizedPath)
    }

    /** Resolves an ABS server-returned path beneath this configured prefix. */
    fun resolveServerPath(path: String): String {
        require(path.isNotBlank()) { "Server media path must not be blank" }
        val candidate = if (SCHEME_PATTERN.containsMatchIn(path)) {
            path
        } else {
            require(path.startsWith('/')) { "Server media path must be absolute" }
            baseUrl + path.removePrefix("/")
        }
        val parsed = parseUri(candidate)
        require(parsed.rawQuery == null && parsed.rawFragment == null) {
            "Server media path must not contain a query or fragment"
        }
        require(allows(candidate)) { "Server media path left the configured endpoint" }
        return candidate
    }

    /** Fails fast before any credential-bearing HTTP request is made. */
    fun requireCleartextAcknowledgement(acknowledged: Boolean) {
        require(!isCleartext || acknowledged) {
            "Cleartext HTTP requires explicit user acknowledgement"
        }
    }

    companion object {
        private const val HTTPS_SCHEME = "https"
        private const val HTTP_SCHEME = "http"

        /** Maximum redirects followed by the remote HTTP client. */
        const val MAX_REDIRECT_HOPS = 3

        fun parse(input: String): ServerAddress {
            val value = input.trim()
            require(value.isNotEmpty()) { "Server address must not be empty" }

            val withScheme = if (SCHEME_PATTERN.containsMatchIn(value)) {
                value
            } else {
                "$HTTPS_SCHEME://$value"
            }
            val uri = parseUri(withScheme)
            require(!uri.isOpaque) { "Server address must be hierarchical" }
            require(uri.scheme.equals(HTTPS_SCHEME, ignoreCase = true) ||
                uri.scheme.equals(HTTP_SCHEME, ignoreCase = true)
            ) { "Server address must use HTTP or HTTPS" }
            require(uri.userInfo == null) { "Server address must not contain user info" }
            require(uri.host != null) { "Server address must contain a valid host" }
            require(uri.query == null) { "Server address must not contain a query" }
            require(uri.fragment == null) { "Server address must not contain a fragment" }
            require(uri.rawAuthority == uri.authority) {
                "Server address must not contain an unsupported or encoded authority"
            }

            val rawPath = uri.rawPath.ifEmpty { "/" }
            val decodedPath = uri.path.ifEmpty { "/" }
            require(decodedPath.startsWith('/')) { "Server address path must be absolute" }
            require(!decodedPath.contains("\\")) { "Server address must not contain backslashes" }
            require(!decodedPath.split('/').any { it == "." || it == ".." }) {
                "Server address must not contain dot segments"
            }
            require(!uri.rawPath.contains("%2f", ignoreCase = true) &&
                !uri.rawPath.contains("%5c", ignoreCase = true) &&
                !uri.rawPath.contains("%2e", ignoreCase = true)
            ) { "Server address must not contain encoded path separators or dot segments" }

            val normalizedScheme = uri.scheme.lowercase(Locale.ROOT)
            val normalizedHost = uri.host.lowercase(Locale.ROOT)
            val normalizedPort = effectivePort(normalizedScheme, uri.port)
            val normalizedPrefix = if (rawPath.endsWith('/')) rawPath else "$rawPath/"
            val normalizedBase = buildString {
                append(normalizedScheme)
                append("://")
                append(formatHost(normalizedHost))
                if (!isDefaultPort(normalizedScheme, normalizedPort)) {
                    append(':').append(normalizedPort)
                }
                append(normalizedPrefix)
            }

            return ServerAddress(
                baseUrl = normalizedBase,
                scheme = normalizedScheme,
                host = normalizedHost,
                port = normalizedPort,
                pathPrefix = normalizedPrefix,
            )
        }

        private val SCHEME_PATTERN = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

        private fun parseUri(value: String): URI = try {
            URI(value)
        } catch (error: URISyntaxException) {
            throw IllegalArgumentException("Invalid server address", error)
        }

        private fun parseUriOrNull(value: String): URI? = try {
            URI(value)
        } catch (_: URISyntaxException) {
            null
        }

        private fun effectivePort(scheme: String?, port: Int): Int = when {
            port >= 0 -> port
            scheme.equals(HTTPS_SCHEME, ignoreCase = true) -> 443
            scheme.equals(HTTP_SCHEME, ignoreCase = true) -> 80
            else -> -1
        }

        private fun isDefaultPort(scheme: String, port: Int): Boolean =
            (scheme == HTTPS_SCHEME && port == 443) || (scheme == HTTP_SCHEME && port == 80)

        private fun formatHost(host: String): String =
            if (host.contains(':') && !host.startsWith('[')) "[$host]" else host

        private fun ServerAddress.pathIsWithinPrefix(path: String): Boolean {
            if (pathPrefix == "/") return path.startsWith('/')
            return path == pathPrefix.removeSuffix("/") || path.startsWith(pathPrefix)
        }
    }
}
