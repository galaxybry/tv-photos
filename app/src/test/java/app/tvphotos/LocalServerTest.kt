package app.tvphotos

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.net.HttpURLConnection
import java.net.URL

/** In-memory SharedPreferences so the test runs on a plain JVM. */
private class FakePrefs : SharedPreferences, SharedPreferences.Editor {
    private val m = HashMap<String, Any?>()
    override fun getAll() = m
    override fun getString(k: String, d: String?) = (m[k] as String?) ?: d
    override fun getStringSet(k: String, d: MutableSet<String>?) = d
    override fun getInt(k: String, d: Int) = (m[k] as Int?) ?: d
    override fun getLong(k: String, d: Long) = (m[k] as Long?) ?: d
    override fun getFloat(k: String, d: Float) = (m[k] as Float?) ?: d
    override fun getBoolean(k: String, d: Boolean) = (m[k] as Boolean?) ?: d
    override fun contains(k: String) = m.containsKey(k)
    override fun edit() = this
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun putString(k: String, v: String?) = apply { m[k] = v }
    override fun putStringSet(k: String, v: MutableSet<String>?) = apply { m[k] = v }
    override fun putInt(k: String, v: Int) = apply { m[k] = v }
    override fun putLong(k: String, v: Long) = apply { m[k] = v }
    override fun putFloat(k: String, v: Float) = apply { m[k] = v }
    override fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
    override fun remove(k: String) = apply { m.remove(k) }
    override fun clear() = apply { m.clear() }
    override fun commit() = true
    override fun apply() {}
}

private class FakeContext : ContextWrapper(null) {
    private val prefs = FakePrefs()
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

class LocalServerTest {
    private lateinit var auth: AuthStore
    private lateinit var server: LocalServer
    private var base = ""

    private class Resp(val code: Int, val body: String, val location: String?, val cookie: String?)

    private fun get(path: String, cookie: String? = null, post: String? = null): Resp {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.setRequestProperty("Host", "192.168.1.5:${server.port}")
        if (cookie != null) c.setRequestProperty("Cookie", cookie)
        if (post != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(post.toByteArray()) }
        }
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        return Resp(code, body, c.getHeaderField("Location"), c.getHeaderField("Set-Cookie")?.substringBefore(';'))
    }

    @Before fun setUp() {
        auth = AuthStore(FakeContext())
        server = LocalServer(auth, {}, {})
        base = "http://127.0.0.1:${server.start()}"
    }

    @After fun tearDown() = server.stop()

    @Test fun pagesNeedPin() {
        for (path in listOf("/", "/setup", "/signin")) {
            val r = get(path)
            assertEquals(200, r.code)
            assertTrue(path, r.body.contains("Enter the 6-digit PIN"))
            assertFalse(path, r.body.contains("Client ID"))
        }
        // Saving settings without the PIN is refused.
        get("/setup", post = "client_id=evil&client_secret=x&redirect_uri=https://evil.example/cb")
        assertEquals("", auth.clientId)
    }

    @Test fun qrPinUnlocksAndSetsCookie() {
        val r = get("/?pin=${server.pin}")
        assertEquals(303, r.code)
        assertEquals("/", r.location)
        val cookie = r.cookie!!
        val home = get("/", cookie)
        assertTrue(home.body.contains("Client ID"))
        // Save settings, then sign-in redirects to Google with PKCE.
        val saved = get("/setup", cookie, "client_id=abc&client_secret=def&redirect_uri=https%3A%2F%2Fme.github.io%2Ftv-photos%2Fcallback.html")
        assertEquals(303, saved.code)
        assertEquals("abc", auth.clientId)
        val signin = get("/signin", cookie)
        assertEquals(302, signin.code)
        assertTrue(signin.location!!.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
        assertTrue(signin.location!!.contains("code_challenge_method=S256"))
    }

    @Test fun builtInRedirectUsedWhenFieldLeftBlank() {
        auth.defaultRedirectUri = "https://owner.github.io/tv-photos/callback.html"
        val cookie = get("/?pin=${server.pin}").cookie!!
        assertTrue(get("/setup", cookie).body.contains("value='https://owner.github.io/tv-photos/callback.html'"))
        get("/setup", cookie, "client_id=abc&client_secret=def&redirect_uri=")
        assertEquals("https://owner.github.io/tv-photos/callback.html", auth.redirectUri)
        assertTrue(auth.isConfigured)
        // An entered value still wins.
        get("/setup", cookie, "client_id=abc&client_secret=&redirect_uri=https%3A%2F%2Fother.example%2Fcb")
        assertEquals("https://other.example/cb", auth.redirectUri)
    }

    @Test fun typedPinFormWorks() {
        val r = get("/pin", post = "pin=${server.pin}&next=%2Fsetup")
        assertEquals(303, r.code)
        assertEquals("/setup", r.location)
    }

    @Test fun wrongPinLocksAfterFiveTries() {
        val wrong = if (server.pin == "123456") "654321" else "123456"
        repeat(5) { assertTrue(get("/?pin=$wrong").body.contains("not right")) }
        val locked = get("/?pin=${server.pin}")
        assertEquals(403, locked.code)
        assertTrue(locked.body.contains("Too many wrong PINs"))
    }

    @Test fun forgedCookieRejected() {
        assertTrue(get("/", "tvp=guess").body.contains("Enter the 6-digit PIN"))
    }

    @Test fun oauthWithoutValidStateIsRejected() {
        val r = get("/oauth?code=x&state=y")
        assertTrue(r.body.contains("Sign-in expired"))
    }

    @Test fun base64urlMatchesJava() {
        val r = java.util.Random(1)
        for (len in 0..70) {
            val b = ByteArray(len).also { r.nextBytes(it) }
            assertEquals(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b), AuthStore.b64url(b))
        }
        // RFC 7636 appendix B example.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            AuthStore.pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun openRedirectBlocked() {
        val r = get("/pin", post = "pin=${server.pin}&next=%2F%2Fevil.example")
        assertEquals("/", r.location)
    }
}
