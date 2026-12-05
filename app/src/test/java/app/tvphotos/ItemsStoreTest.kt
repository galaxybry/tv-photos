package app.tvphotos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

/** A picker API that answers from memory instead of Google. */
private class FakeApi : PickerApi(null) {
    val sessions = HashMap<String, List<String>>()   // session -> item ids
    val expired = HashSet<String>()
    var urlVersion = 1
    val deleted = ArrayList<String>()

    fun items(session: String, vararg ids: String): List<MediaItem> {
        sessions[session] = ids.toList()
        return ids.map { item(it, session) }
    }

    private fun item(id: String, session: String) =
        MediaItem(id, id.startsWith("v"), "https://x/$id?v=$urlVersion", "image/jpeg", "$id.jpg", session)

    override fun listMediaItems(sessionId: String): List<MediaItem> {
        if (sessionId in expired) throw SessionExpiredException("gone")
        return sessions[sessionId].orEmpty().map { item(it, sessionId) }
    }

    override fun deleteSession(id: String) { synchronized(deleted) { deleted += id } }
}

class ItemsStoreTest {
    private lateinit var file: File
    private lateinit var api: FakeApi
    private var now = 1_000_000L
    private fun store() = ItemsStore(file, null, api) { now }
    private fun ids(s: ItemsStore) = s.freshItems().map { it.id }

    @Before fun setUp() {
        file = File.createTempFile("items", ".json").also { it.delete() }
        api = FakeApi()
    }

    @Test fun addMoreAppendsAndSkipsDuplicates() {
        val s = store()
        s.replace("s1", api.items("s1", "a", "b"))
        val added = s.append("s2", api.items("s2", "b", "c", "d"))
        assertEquals(2, added)
        assertEquals(listOf("a", "b", "c", "d"), ids(s))
    }

    @Test fun pickNewSetReplacesAll() {
        val s = store()
        s.replace("s1", api.items("s1", "a"))
        s.append("s2", api.items("s2", "b"))
        s.replace("s3", api.items("s3", "z"))
        assertEquals(listOf("z"), ids(s))
        Thread.sleep(100)
        assertTrue(api.deleted.containsAll(listOf("s1", "s2")))
    }

    @Test fun refreshUpdatesUrlsForAllSessionsAndKeepsOrder() {
        val s = store()
        s.replace("s1", api.items("s1", "a", "b"))
        s.append("s2", api.items("s2", "c"))
        api.urlVersion = 2
        now += ItemsStore.MAX_AGE_MS + 1
        val list = s.freshItems()
        assertEquals(listOf("a", "b", "c"), list.map { it.id })
        assertTrue(list.all { it.baseUrl.endsWith("v=2") })
    }

    @Test fun expiredSessionDropsOnlyItsItems() {
        val s = store()
        s.replace("s1", api.items("s1", "a", "b"))
        s.append("s2", api.items("s2", "c"))
        api.expired += "s1"
        now += ItemsStore.MAX_AGE_MS + 1
        assertEquals(listOf("c"), ids(s))
        assertEquals(2, s.droppedNotice)
    }

    @Test fun allExpiredAsksToPickAgain() {
        val s = store()
        s.replace("s1", api.items("s1", "a"))
        api.expired += "s1"
        now += ItemsStore.MAX_AGE_MS + 1
        try { s.freshItems(); fail("expected SessionExpiredException") } catch (e: SessionExpiredException) {}
        assertEquals(0, s.count)
    }

    @Test fun addMoreAfterOldPicksExpiredKeepsNewPick() {
        val s = store()
        s.replace("s1", api.items("s1", "a"))
        api.expired += "s1"
        now += ItemsStore.MAX_AGE_MS + 1
        s.append("s2", api.items("s2", "n1", "n2"))
        assertEquals(listOf("n1", "n2"), ids(s))
    }

    @Test fun addMoreWithOnlyDuplicatesDiscardsTheSession() {
        val s = store()
        s.replace("s1", api.items("s1", "a"))
        assertEquals(0, s.append("s2", api.items("s2", "a")))
        Thread.sleep(100)
        assertTrue("s2" in api.deleted)
        // s2 is no longer tracked, so a later refresh does not ask Google about it.
        api.expired += "s2"
        now += ItemsStore.MAX_AGE_MS + 1
        assertEquals(listOf("a"), ids(s))
    }

    @Test fun savedSetSurvivesRestartIncludingOldFormat() {
        val s = store()
        s.replace("s1", api.items("s1", "a"))
        s.append("s2", api.items("s2", "b"))
        assertEquals(listOf("a", "b"), ids(store()))
        // File written by the previous app version (single sessionId).
        file.writeText("""{"sessionId":"old","fetchedAt":$now,"items":[{"id":"x","isVideo":false,"baseUrl":"u","mimeType":"","filename":""}]}""")
        api.sessions["old"] = listOf("x")
        val legacy = store()
        now += ItemsStore.MAX_AGE_MS + 1
        assertEquals(listOf("x"), ids(legacy))
    }
}
