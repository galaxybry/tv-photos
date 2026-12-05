package app.tvphotos

import org.json.JSONObject
import java.net.URLEncoder

data class PickerSession(
    val id: String,
    val pickerUri: String,
    val mediaItemsSet: Boolean,
    val pollIntervalMs: Long,
    val timeoutMs: Long,
)

data class MediaItem(
    val id: String,
    val isVideo: Boolean,
    val baseUrl: String,
    val mimeType: String,
    val filename: String,
    val sessionId: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("isVideo", isVideo).put("baseUrl", baseUrl)
        .put("mimeType", mimeType).put("filename", filename).put("sessionId", sessionId)

    companion object {
        fun fromJson(o: JSONObject, defaultSession: String = "") = MediaItem(
            o.getString("id"), o.getBoolean("isVideo"), o.getString("baseUrl"),
            o.optString("mimeType"), o.optString("filename"),
            o.optString("sessionId").ifBlank { defaultSession },
        )
    }
}

/** Thrown when the picker session is gone; the user has to pick again. */
class SessionExpiredException(msg: String) : Exception(msg)

/** Google Photos Picker API (photospicker.googleapis.com). All calls block: use a background thread. */
open class PickerApi(private val auth: AuthStore?) {

    private fun headers() = mapOf("Authorization" to "Bearer ${auth!!.accessToken()}")

    private fun check(res: HttpResult, what: String): JSONObject {
        if (res.code == 401) {
            throw SignInRequiredException("Google rejected the sign-in. Please sign in again.")
        }
        if (res.code == 404 || (res.code == 400 && res.body.contains("FAILED_PRECONDITION"))) {
            throw SessionExpiredException("The picked photos have expired. Please pick again.")
        }
        if (!res.ok) {
            val err = runCatching { JSONObject(res.body).getJSONObject("error") }.getOrNull()
            val detail = err?.let { listOf(it.optString("status"), it.optString("message")).filter(String::isNotBlank).joinToString(": ") }
            throw Exception("$what failed (${res.code}) ${detail?.ifBlank { null } ?: res.body.take(300)}")
        }
        return if (res.body.isBlank()) JSONObject() else JSONObject(res.body)
    }

    fun createSession(): PickerSession =
        parseSession(check(Http.request("POST", "$BASE/sessions", headers(), "{}"), "Create session"))

    fun getSession(id: String): PickerSession =
        parseSession(check(Http.request("GET", "$BASE/sessions/${enc(id)}", headers()), "Check session"))

    open fun deleteSession(id: String) {
        runCatching { Http.request("DELETE", "$BASE/sessions/${enc(id)}", headers()) }
    }

    open fun listMediaItems(sessionId: String): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        var pageToken: String? = null
        do {
            var url = "$BASE/mediaItems?sessionId=${enc(sessionId)}&pageSize=100"
            if (pageToken != null) url += "&pageToken=${enc(pageToken)}"
            val json = check(Http.request("GET", url, headers()), "List media")
            val arr = json.optJSONArray("mediaItems")
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val file = o.optJSONObject("mediaFile") ?: continue
                val base = file.optString("baseUrl")
                if (base.isBlank()) continue
                val mime = file.optString("mimeType")
                out += MediaItem(
                    id = o.optString("id"),
                    isVideo = o.optString("type") == "VIDEO" || mime.startsWith("video/"),
                    baseUrl = base,
                    mimeType = mime,
                    filename = file.optString("filename"),
                    sessionId = sessionId,
                )
            }
            pageToken = json.optString("nextPageToken", "").ifBlank { null }
        } while (pageToken != null)
        return out
    }

    private fun parseSession(o: JSONObject): PickerSession {
        val poll = o.optJSONObject("pollingConfig")
        return PickerSession(
            id = o.getString("id"),
            pickerUri = o.optString("pickerUri"),
            mediaItemsSet = o.optBoolean("mediaItemsSet", false),
            pollIntervalMs = parseDuration(poll?.optString("pollInterval"), 5_000),
            timeoutMs = parseDuration(poll?.optString("timeoutIn"), 30 * 60_000),
        )
    }

    companion object {
        private const val BASE = "https://photospicker.googleapis.com/v1"
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** Parses protobuf Duration strings like "5s" or "1.5s". */
        fun parseDuration(s: String?, default: Long): Long {
            if (s.isNullOrBlank()) return default
            val n = s.removeSuffix("s").toDoubleOrNull() ?: return default
            return (n * 1000).toLong()
        }
    }
}
