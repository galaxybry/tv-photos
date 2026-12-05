package app.tvphotos

import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tiny web server on the TV, reachable from a phone on the same Wi-Fi.
 * It is used to (1) enter the Google OAuth client details once and
 * (2) start Google sign-in on the phone and receive the result.
 */
class LocalServer(
    private val auth: AuthStore,
    private val onSignedIn: () -> Unit,
    private val onConfigChanged: () -> Unit,
) {
    private var server: ServerSocket? = null
    private val main = Handler(Looper.getMainLooper())

    // The one sign-in attempt in progress.
    @Volatile private var pendingState: String? = null
    @Volatile private var pendingVerifier: String? = null

    val port: Int get() = server?.localPort ?: 0

    /** Shown on the TV. Proves the person on the phone can see the TV screen. */
    val pin: String = (SecureRandom().nextInt(900_000) + 100_000).toString()
    private val sessionCookie = AuthStore.randomToken(24)
    private val failedPins = AtomicInteger(0)

    fun start(): Int {
        if (server != null) return port
        val s = runCatching { ServerSocket(PREFERRED_PORT) }.getOrElse { ServerSocket(0) }
        server = s
        Thread({
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                Thread { handle(client) }.start()
            }
        }, "LocalServer").start()
        return s.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun handle(socket: Socket): Unit = socket.use { sock ->
        sock.soTimeout = 15_000
        val input = BufferedInputStream(sock.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val method = parts[0]
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = parseForm(target.substringAfter('?', ""))
        val len = headers["content-length"]?.toIntOrNull()?.coerceAtMost(16_384) ?: 0
        val body = if (len > 0) String(readBytes(input, len)) else ""
        val host = headers["host"] ?: ""

        val (status, extraHeaders, html) = try {
            val cookies = parseCookies(headers["cookie"].orEmpty())
            if (path == "/oauth" || cookies["tvp"] == sessionCookie) {
                route(method, path, query, parseForm(body), host)
            } else {
                checkPin(method, path, query, parseForm(body))
            }
        } catch (e: Exception) {
            Triple("500 Internal Server Error", emptyMap(), page("Error", "<p>${esc(e.message ?: e.toString())}</p><p><a href='/'>Back</a></p>"))
        }
        val bytes = html.toByteArray()
        val out = StringBuilder("HTTP/1.1 $status\r\n")
            .append("Content-Type: text/html; charset=utf-8\r\n")
            .append("Content-Length: ${bytes.size}\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Connection: close\r\n")
        extraHeaders.forEach { (k, v) -> out.append("$k: $v\r\n") }
        out.append("\r\n")
        sock.getOutputStream().apply {
            write(out.toString().toByteArray())
            write(bytes)
            flush()
        }
        Unit
    }

    /** Gate for every page except /oauth (which is protected by the one-time state value). */
    private fun checkPin(
        method: String, path: String, query: Map<String, String>, form: Map<String, String>,
    ): Triple<String, Map<String, String>, String> {
        if (failedPins.get() >= MAX_PIN_TRIES) {
            return Triple("403 Forbidden", emptyMap(), page("Locked",
                "<p>Too many wrong PINs. On the TV, press Back and open the sign-in screen again to get a new PIN.</p>"))
        }
        val given = (if (method == "POST" && path == "/pin") form["pin"] else query["pin"])?.trim()
        if (given != null) {
            if (constantTimeEquals(given, pin)) {
                failedPins.set(0)
                val next = form["next"]?.takeIf { it.startsWith("/") && !it.startsWith("//") } ?: path.takeIf { it != "/pin" } ?: "/"
                return Triple("303 See Other", mapOf(
                    "Location" to next,
                    "Set-Cookie" to "tvp=$sessionCookie; Path=/; HttpOnly; SameSite=Lax",
                ), "")
            }
            failedPins.incrementAndGet()
        }
        val next = if (path == "/pin") "/" else path
        val error = if (given != null) "<p class='err'>That PIN is not right.</p>" else ""
        return Triple("200 OK", emptyMap(), page("Enter PIN", error + """
            <p>Enter the 6-digit PIN shown on your TV.</p>
            <form method='post' action='/pin'>
              <input type='hidden' name='next' value='${esc(next)}'>
              <label>PIN<input name='pin' inputmode='numeric' pattern='[0-9]*' maxlength='6' autocomplete='off' autofocus></label>
              <button class='btn' type='submit'>Continue</button>
            </form>
        """.trimIndent()))
    }

    private fun route(
        method: String, path: String, query: Map<String, String>, form: Map<String, String>, host: String,
    ): Triple<String, Map<String, String>, String> {
        val ok = "200 OK"
        return when {
            path == "/" && !auth.isConfigured -> Triple(ok, emptyMap(), setupPage())
            path == "/" -> Triple(ok, emptyMap(), homePage())
            path == "/setup" && method == "GET" -> Triple(ok, emptyMap(), setupPage())
            path == "/setup" && method == "POST" -> {
                val id = form["client_id"].orEmpty().trim()
                val secret = form["client_secret"].orEmpty().trim()
                val redirect = form["redirect_uri"].orEmpty().trim().ifEmpty { auth.defaultRedirectUri }
                if (id.isEmpty() || redirect.isEmpty() || (secret.isEmpty() && auth.clientSecret.isEmpty())) {
                    Triple(ok, emptyMap(), setupPage("Please fill in the client ID, client secret and redirect URI."))
                } else if (!redirect.startsWith("https://")) {
                    Triple(ok, emptyMap(), setupPage("The redirect URI must start with https://"))
                } else {
                    auth.clientId = id
                    if (secret.isNotEmpty()) auth.clientSecret = secret
                    auth.redirectUri = redirect
                    main.post(onConfigChanged)
                    Triple("303 See Other", mapOf("Location" to "/"), "")
                }
            }
            path == "/signin" -> {
                if (!auth.isConfigured) return Triple("303 See Other", mapOf("Location" to "/setup"), "")
                if (!HOST_RE.matches(host)) {
                    return Triple(ok, emptyMap(), page("Error", "<p>Open this page using the TV's IP address shown on screen.</p>"))
                }
                val verifier = AuthStore.randomToken(48)
                // The state tells the GitHub Pages callback page where to send the phone back to.
                val state = AuthStore.b64url(host.toByteArray()) + "." + AuthStore.randomToken(16)
                pendingVerifier = verifier
                pendingState = state
                Triple("302 Found", mapOf("Location" to auth.buildAuthUrl(state, AuthStore.pkceChallenge(verifier))), "")
            }
            path == "/oauth" -> {
                val err = query["error"]
                val code = query["code"]
                val state = query["state"]
                when {
                    err != null -> Triple(ok, emptyMap(), page("Sign-in cancelled", "<p>${esc(err)}</p><p><a href='/'>Try again</a></p>"))
                    code == null || state == null || state != pendingState ->
                        Triple(ok, emptyMap(), page("Sign-in expired", "<p>This sign-in link is no longer valid.</p><p><a href='/'>Start again</a></p>"))
                    else -> {
                        val verifier = pendingVerifier!!
                        pendingState = null
                        pendingVerifier = null
                        auth.exchangeCode(code, verifier)
                        main.post(onSignedIn)
                        Triple(ok, emptyMap(), page("Signed in", "<p>&#10003; You're signed in. Look at your TV.</p><p>You can close this page.</p>"))
                    }
                }
            }
            else -> Triple("404 Not Found", emptyMap(), page("Not found", "<p><a href='/'>Home</a></p>"))
        }
    }

    private fun homePage() = page(
        "TV Photos",
        (if (auth.isSignedIn) "<p>&#10003; The TV is signed in. You can sign in again to switch accounts.</p>" else "") +
            "<p><a class='btn' href='/signin'>Sign in with Google</a></p>" +
            "<p class='small'>Your iPhone and the TV must be on the same Wi-Fi.</p>" +
            "<p class='small'><a href='/setup'>Change Google Cloud client settings</a></p>"
    )

    private fun setupPage(error: String? = null) = page(
        "TV Photos setup",
        (error?.let { "<p class='err'>${esc(it)}</p>" } ?: "") +
            """
            <p>Paste the client ID and client secret from your Google Cloud OAuth client (type: Web application).
            The redirect URI is filled in already.</p>
            <form method='post' action='/setup'>
              <label>Client ID<input name='client_id' value='${esc(auth.clientId)}' autocapitalize='off' autocorrect='off'></label>
              <label>Client secret ${if (auth.clientSecret.isNotEmpty()) "<span class='small'>(saved; leave blank to keep)</span>" else ""}
                <input name='client_secret' type='password' autocapitalize='off' autocorrect='off'></label>
              <label>Authorized redirect URI<input name='redirect_uri' value='${esc(auth.redirectUri)}'
                placeholder='https://YOUR-NAME.github.io/tv-photos/callback.html' autocapitalize='off' autocorrect='off'></label>
              <button class='btn' type='submit'>Save</button>
            </form>
            """.trimIndent()
    )

    private fun page(title: String, body: String) = """
        <!DOCTYPE html><html><head><meta charset='utf-8'>
        <meta name='viewport' content='width=device-width,initial-scale=1'>
        <title>${esc(title)}</title>
        <style>
          body{font-family:-apple-system,system-ui,sans-serif;max-width:560px;margin:24px auto;padding:0 16px;line-height:1.5;color:#222}
          label{display:block;margin:14px 0;font-weight:600}
          input{display:block;width:100%;box-sizing:border-box;font-size:16px;padding:10px;margin-top:4px;border:1px solid #bbb;border-radius:8px}
          .btn{display:inline-block;background:#1a73e8;color:#fff;text-decoration:none;border:0;border-radius:8px;padding:12px 20px;font-size:17px}
          .small{font-size:14px;color:#666;font-weight:400}.err{color:#b00020}
        </style></head><body><h1>${esc(title)}</h1>$body</body></html>
    """.trimIndent()

    companion object {
        const val PREFERRED_PORT = 8765
        private const val MAX_PIN_TRIES = 5
        private val HOST_RE = Regex("""^\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}:\d{1,5}$""")

        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("'", "&#39;").replace("\"", "&quot;")

        fun parseCookies(header: String): Map<String, String> =
            header.split(';').mapNotNull {
                val i = it.indexOf('=')
                if (i > 0) it.substring(0, i).trim() to it.substring(i + 1).trim() else null
            }.toMap()

        private fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var r = 0
            for (i in a.indices) r = r or (a[i].code xor b[i].code)
            return r == 0
        }

        fun parseForm(s: String): Map<String, String> =
            if (s.isEmpty()) emptyMap() else s.split('&').filter { it.isNotEmpty() }.associate {
                val k = it.substringBefore('=')
                val v = it.substringAfter('=', "")
                URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
            }

        /** The TV's private IPv4 address on the local network, if any. */
        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        private fun readLine(input: InputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c == -1) return if (sb.isEmpty()) null else sb.toString()
                if (c == '\n'.code) return sb.toString().trimEnd('\r')
                if (sb.length > 8192) return null
                sb.append(c.toChar())
            }
        }

        private fun readBytes(input: InputStream, n: Int): ByteArray {
            val buf = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = input.read(buf, off, n - off)
                if (r == -1) break
                off += r
            }
            return buf.copyOf(off)
        }
    }
}
