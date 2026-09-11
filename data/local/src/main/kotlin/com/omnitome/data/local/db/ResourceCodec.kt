package com.omnitome.data.local.db

import android.net.Uri
import com.omnitome.model.PlaybackResource
import org.json.JSONObject

/** Serializes [PlaybackResource] into the columns stored on [BookPartEntity]. */
object ResourceCodec {
    const val KIND_LOCAL = "LOCAL"
    const val KIND_REMOTE = "REMOTE"

    fun toColumns(resource: PlaybackResource): Columns = when (resource) {
        is PlaybackResource.Local -> Columns(KIND_LOCAL, resource.uri.toString(), null)
        is PlaybackResource.Remote -> Columns(KIND_REMOTE, resource.uri.toString(), headersToJson(resource.headers))
    }

    fun fromColumns(kind: String, uri: String, headersJson: String?): PlaybackResource = when (kind) {
        KIND_REMOTE -> PlaybackResource.Remote(Uri.parse(uri), headersFromJson(headersJson))
        else -> PlaybackResource.Local(Uri.parse(uri))
    }

    private fun headersToJson(headers: Map<String, String>): String {
        val json = JSONObject()
        headers.forEach { (k, v) -> json.put(k, v) }
        return json.toString()
    }

    private fun headersFromJson(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        val obj = JSONObject(json)
        val result = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            result[k] = obj.optString(k)
        }
        return result
    }

    data class Columns(val kind: String, val uri: String, val headersJson: String?)
}
