package app.tvphotos

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/** Thrown when the user has to sign in again (no token, or Google revoked/expired it). */
class SignInRequiredException(msg: String) : Exception(msg)

class AuthStore(context: Context) {
    private val prefs = context.getSharedPreferences("auth", Context.MODE_PRIVATE)

    var clientId: String
        get() = prefs.getString("client_id", "") ?: ""
        set(v) = prefs.edit().putString("client_id", v.trim()).apply()
    var clientSecret: String
        get() = prefs.getString("client_secret", "") ?: ""
        set(v) = prefs.edit().putString("client_secret", v.trim()).apply()
    /** Saved value, or the address built into the app if none was entered. */
    var redirectUri: String
        get() = (prefs.getString("redirect_uri", "") ?: "").ifBlank { defaultRedirectUri }
        set(v) = prefs.edit().putString("redirect_uri", v.trim()).apply()

    /** Set from the GitHub repository at build time; overridable for tests. */
    var defaultRedirectUri: String = BuildConfig.DEFAULT_REDIRECT_URI

    private var refreshToken: String?
        get() = prefs.getString("refresh_token", null)
        set(v) = prefs.edit().putString("refresh_token", v).apply()
    private var accessToken: String?
        get() = prefs.getString("access_token", null)
        set(v) = prefs.edit().putString("access_token", v).apply()
    private var accessExpiry: Long
        get() = prefs.getLong("access_expiry", 0)
        set(v) = prefs.edit().putLong("access_expiry", v).apply()

    val isConfigured get() = clientId.isNotBlank() && clientSecret.isNotBlank() && redirectUri.isNotBlank()
    val isSignedIn get() = refreshToken != null

    fun signOut() {
        prefs.edit().remove("refresh_token").remove("access_token").remove("access_expiry").apply()
    }

    fun buildAuthUrl(state: String, codeChallenge: String): String {
        val q = Http.form(
            linkedMapOf(
                "client_id" to clientId,
                "redirect_uri" to redirectUri,
                "response_type" to "code",
                "scope" to SCOPE,
                "access_type" to "offline",
                "prompt" to "consent",
                "include_granted_scopes" to "true",
                "state" to state,
                "code_challenge" to codeChallenge,
                "code_challenge_method" to "S256",
            )
        )
        return "https://accounts.google.com/o/oauth2/v2/auth?$q"
    }

    /** Exchanges an authorization code for tokens. Runs on a background thread. */
    fun exchangeCode(code: String, codeVerifier: String) {
        val res = Http.request(
            "POST", TOKEN_URL,
            body = Http.form(
                mapOf(
                    "code" to code,
                    "client_id" to clientId,
                    "client_secret" to clientSecret,
                    "redirect_uri" to redirectUri,
                    "grant_type" to "authorization_code",
                    "code_verifier" to codeVerifier,
                )
            ),
            contentType = "application/x-www-form-urlencoded",
        )
        if (!res.ok) throw Exception("Google rejected the sign-in (${res.code}): ${res.body}")
        val json = JSONObject(res.body)
        val rt = json.optString("refresh_token", "")
        if (rt.isBlank()) throw Exception("Google did not return a refresh token: ${res.body}")
        refreshToken = rt
        saveAccess(json)
    }

    /** Returns a valid access token, refreshing it if needed. Call off the main thread. */
    @Synchronized
    fun accessToken(): String {
        val rt = refreshToken ?: throw SignInRequiredException("Not signed in")
        val cached = accessToken
        if (cached != null && System.currentTimeMillis() < accessExpiry - 120_000) return cached
        val res = Http.request(
            "POST", TOKEN_URL,
            body = Http.form(
                mapOf(
                    "client_id" to clientId,
                    "client_secret" to clientSecret,
                    "refresh_token" to rt,
                    "grant_type" to "refresh_token",
                )
            ),
            contentType = "application/x-www-form-urlencoded",
        )
        if (res.code == 400 || res.code == 401) {
            // invalid_grant: token expired or revoked -> user must sign in again.
            signOut()
            throw SignInRequiredException("Your Google sign-in expired. Please sign in again.")
        }
        if (!res.ok) throw Exception("Token refresh failed (${res.code}): ${res.body}")
        saveAccess(JSONObject(res.body))
        return accessToken!!
    }

    private fun saveAccess(json: JSONObject) {
        accessToken = json.getString("access_token")
        accessExpiry = System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private val random = SecureRandom()

        fun randomToken(bytes: Int = 32): String {
            val b = ByteArray(bytes).also { random.nextBytes(it) }
            return b64url(b)
        }

        private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        /** Base64url without padding (RFC 4648 section 5), as PKCE requires. */
        fun b64url(b: ByteArray): String {
            val sb = StringBuilder((b.size * 4 + 2) / 3)
            var i = 0
            while (i < b.size) {
                val n = (b[i].toInt() and 0xff shl 16) or
                    ((if (i + 1 < b.size) b[i + 1].toInt() and 0xff else 0) shl 8) or
                    (if (i + 2 < b.size) b[i + 2].toInt() and 0xff else 0)
                val chars = when (b.size - i) { 1 -> 2; 2 -> 3; else -> 4 }
                for (k in 0 until chars) sb.append(B64[(n shr (18 - 6 * k)) and 0x3f])
                i += 3
            }
            return sb.toString()
        }

        fun pkceChallenge(verifier: String): String =
            b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}
