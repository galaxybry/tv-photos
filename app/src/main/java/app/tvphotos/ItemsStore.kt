package app.tvphotos

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Remembers the current picker session and its media items.
 * Google's media URLs are only valid for about 60 minutes, so they are re-listed
 * from the session when older than [MAX_AGE_MS].
 */
class ItemsStore(context: Context, auth: AuthStore) {
    val api = PickerApi(auth)
    private val file = File(context.filesDir, "items.json")
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private var sessionId: String? = null
    private var fetchedAt: Long = 0
    private var items: List<MediaItem> = emptyList()

    var slideSeconds: Int
        get() = prefs.getInt("slide_seconds", 8)
        set(v) = prefs.edit().putInt("slide_seconds", v).apply()

    init { load() }

    val count get() = items.size
    val hasItems get() = items.isNotEmpty()

    @Synchronized
    fun replace(newSessionId: String, newItems: List<MediaItem>) {
        val old = sessionId
        sessionId = newSessionId
        items = newItems
        fetchedAt = System.currentTimeMillis()
        save()
        if (old != null && old != newSessionId) Thread { api.deleteSession(old) }.start()
    }

    @Synchronized
    fun clear() {
        sessionId?.let { id -> Thread { api.deleteSession(id) }.start() }
        sessionId = null
        items = emptyList()
        fetchedAt = 0
        file.delete()
    }

    /** Items with URLs that are still valid. Call off the main thread. */
    @Synchronized
    fun freshItems(): List<MediaItem> {
        val id = sessionId ?: return emptyList()
        if (System.currentTimeMillis() - fetchedAt > MAX_AGE_MS) {
            val list = api.listMediaItems(id)
            if (list.isEmpty()) throw SessionExpiredException("The picked photos have expired. Please pick again.")
            items = list
            fetchedAt = System.currentTimeMillis()
            save()
        }
        return items
    }

    private fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        file.writeText(
            JSONObject().put("sessionId", sessionId).put("fetchedAt", fetchedAt).put("items", arr).toString()
        )
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val o = JSONObject(file.readText())
            sessionId = o.optString("sessionId").ifBlank { null }
            fetchedAt = o.optLong("fetchedAt")
            val arr = o.getJSONArray("items")
            items = (0 until arr.length()).map { MediaItem.fromJson(arr.getJSONObject(it)) }
        }
    }

    companion object {
        private const val MAX_AGE_MS = 45 * 60_000L
    }
}
