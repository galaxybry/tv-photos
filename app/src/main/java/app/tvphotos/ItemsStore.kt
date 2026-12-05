package app.tvphotos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Remembers the picked media items, which can come from several picker sessions
 * ("Add more" adds a session; "Pick new set" replaces them all).
 * Google's media URLs are only valid for about 60 minutes, so every session is
 * re-listed when the URLs are older than [MAX_AGE_MS]. Items from a session that
 * Google has ended are dropped; the rest are kept.
 */
class ItemsStore(
    private val file: File,
    private val settings: android.content.SharedPreferences?,
    val api: PickerApi,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: android.content.Context, auth: AuthStore) : this(
        File(context.filesDir, "items.json"),
        context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE),
        PickerApi(auth),
    )

    private var sessions: List<String> = emptyList()
    private var fetchedAt: Long = 0
    private var items: List<MediaItem> = emptyList()

    /** Set when the last refresh dropped items from ended sessions; read once by the UI. */
    @Volatile var droppedNotice: Int = 0

    var slideSeconds: Int
        get() = settings?.getInt("slide_seconds", 8) ?: 8
        set(v) { settings?.edit()?.putInt("slide_seconds", v)?.apply() }

    init { load() }

    val count get() = items.size
    val hasItems get() = items.isNotEmpty()

    /** "Pick new set": replaces everything with one session's items. */
    @Synchronized
    fun replace(newSessionId: String, newItems: List<MediaItem>) {
        val old = sessions.filter { it != newSessionId }
        sessions = listOf(newSessionId)
        items = dedupe(newItems)
        fetchedAt = clock()
        save()
        deleteLater(old)
    }

    /**
     * "Add more": adds a session's items after the current ones, skipping duplicates.
     * The existing URLs are refreshed first if they are getting old, so every
     * item ends up with fresh URLs. Returns the number of new items added.
     */
    @Synchronized
    fun append(newSessionId: String, newItems: List<MediaItem>): Int {
        if (sessions.isEmpty()) { replace(newSessionId, newItems); return items.size }
        val before = try {
            refreshIfStale()
        } catch (e: SessionExpiredException) {
            // Everything picked earlier has expired: the new pick becomes the whole set.
            droppedNotice = count
            replace(newSessionId, newItems)
            return items.size
        }
        val known = before.mapTo(HashSet()) { it.id }
        val added = newItems.filter { known.add(it.id) }
        sessions = if (newSessionId in sessions) sessions else sessions + newSessionId
        items = before + added
        save()
        // A session that contributed nothing new is not needed.
        if (added.isEmpty() && before.none { it.sessionId == newSessionId }) {
            sessions = sessions - newSessionId
            save()
            deleteLater(listOf(newSessionId))
        }
        return added.size
    }

    @Synchronized
    fun clear() {
        deleteLater(sessions)
        sessions = emptyList()
        items = emptyList()
        fetchedAt = 0
        file.delete()
    }

    /** Items with URLs that are still valid. Call off the main thread. */
    @Synchronized
    fun freshItems(): List<MediaItem> = refreshIfStale()

    private fun refreshIfStale(): List<MediaItem> {
        if (sessions.isEmpty()) return emptyList()
        if (clock() - fetchedAt <= MAX_AGE_MS) return items
        val alive = ArrayList<String>()
        val fresh = ArrayList<MediaItem>()
        for (id in sessions) {
            val list = try {
                api.listMediaItems(id)
            } catch (e: SessionExpiredException) {
                emptyList()
            }
            if (list.isNotEmpty()) { alive += id; fresh += list }
        }
        val dropped = items.count { it.sessionId !in alive }
        if (fresh.isEmpty()) {
            clear()
            throw SessionExpiredException("The picked photos have expired. Please pick again.")
        }
        // Keep the user's order: existing items first (in their order), then anything new.
        val byId = LinkedHashMap<String, MediaItem>()
        fresh.forEach { byId.putIfAbsent(it.id, it) }
        val ordered = items.mapNotNull { byId.remove(it.id) } + byId.values
        sessions = alive
        items = ordered
        fetchedAt = clock()
        if (dropped > 0) droppedNotice = dropped
        save()
        return items
    }

    private fun dedupe(list: List<MediaItem>): List<MediaItem> {
        val seen = HashSet<String>()
        return list.filter { seen.add(it.id) }
    }

    private fun deleteLater(ids: List<String>) {
        if (ids.isEmpty()) return
        Thread { ids.forEach { api.deleteSession(it) } }.start()
    }

    private fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        file.writeText(
            JSONObject()
                .put("sessions", JSONArray(sessions))
                .put("fetchedAt", fetchedAt)
                .put("items", arr)
                .toString()
        )
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val o = JSONObject(file.readText())
            val arrS = o.optJSONArray("sessions")
            // Older versions stored a single "sessionId".
            val legacy = o.optString("sessionId", "")
            sessions = if (arrS != null) (0 until arrS.length()).map { arrS.getString(it) }
                else listOfNotNull(legacy.ifBlank { null })
            fetchedAt = o.optLong("fetchedAt")
            val arr = o.getJSONArray("items")
            items = (0 until arr.length()).map { MediaItem.fromJson(arr.getJSONObject(it), legacy) }
        }
    }

    companion object {
        const val MAX_AGE_MS = 45 * 60_000L
    }
}
