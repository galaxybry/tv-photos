package app.tvphotos

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private val app get() = App.instance
    private var server: LocalServer? = null

    private lateinit var signInPanel: View
    private lateinit var homePanel: View
    private lateinit var qr: ImageView
    private lateinit var signInText: TextView
    private lateinit var status: TextView
    private lateinit var speedButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        signInPanel = findViewById(R.id.signInPanel)
        homePanel = findViewById(R.id.homePanel)
        qr = findViewById(R.id.signInQr)
        signInText = findViewById(R.id.signInText)
        status = findViewById(R.id.status)
        speedButton = findViewById(R.id.speedButton)

        findViewById<Button>(R.id.gridButton).setOnClickListener {
            startActivity(Intent(this, GridActivity::class.java))
        }
        findViewById<Button>(R.id.slideshowButton).setOnClickListener {
            startActivity(Intent(this, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_SLIDESHOW, true))
        }
        findViewById<Button>(R.id.pickButton).setOnClickListener {
            startActivity(Intent(this, PickActivity::class.java))
        }
        findViewById<Button>(R.id.addButton).setOnClickListener {
            startActivity(Intent(this, PickActivity::class.java).putExtra(PickActivity.EXTRA_ADD, true))
        }
        speedButton.setOnClickListener {
            val options = intArrayOf(5, 8, 15, 30, 60)
            val next = options.firstOrNull { it > app.items.slideSeconds } ?: options[0]
            app.items.slideSeconds = next
            refresh()
        }
        findViewById<Button>(R.id.accountButton).setOnClickListener { showSignIn(force = true) }
        findViewById<Button>(R.id.signOutButton).setOnClickListener {
            app.items.clear()
            app.auth.signOut()
            refresh()
        }
        findViewById<Button>(R.id.backHomeButton).setOnClickListener {
            if (app.auth.isSignedIn) { stopServer(); refresh() }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        stopServer()
    }

    private fun refresh() {
        if (!app.auth.isSignedIn) { showSignIn(force = false); return }
        stopServer()
        signInPanel.visibility = View.GONE
        homePanel.visibility = View.VISIBLE
        val has = app.items.hasItems
        findViewById<Button>(R.id.gridButton).isEnabled = has
        findViewById<Button>(R.id.slideshowButton).isEnabled = has
        findViewById<Button>(R.id.addButton).visibility = if (has) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.pickButton).setText(if (has) R.string.pick_new_set else R.string.pick)
        status.text = if (has) getString(R.string.status_items, app.items.count) else getString(R.string.status_none)
        speedButton.text = getString(R.string.slideshow_speed, app.items.slideSeconds)
        (if (has) findViewById<Button>(R.id.gridButton) else findViewById<Button>(R.id.pickButton)).requestFocus()
    }

    private fun showSignIn(force: Boolean) {
        homePanel.visibility = View.GONE
        signInPanel.visibility = View.VISIBLE
        findViewById<Button>(R.id.backHomeButton).visibility = if (force && app.auth.isSignedIn) View.VISIBLE else View.GONE
        val ip = LocalServer.localIp()
        if (ip == null) {
            qr.setImageDrawable(null)
            signInText.text = getString(R.string.no_network)
            return
        }
        val s = server ?: LocalServer(
            app.auth,
            onSignedIn = { stopServer(); refresh() },
            onConfigChanged = { if (server != null) showSignIn(force) },
        ).also { server = it }
        val port = s.start()
        val url = "http://$ip:$port/"
        // The QR code includes the PIN, so scanning it unlocks the page directly.
        qr.setImageBitmap(Qr.bitmap(url + "?pin=" + s.pin))
        signInText.text = getString(
            if (app.auth.isConfigured) R.string.sign_in_instructions else R.string.setup_instructions, url, s.pin
        )
    }

    private fun stopServer() {
        server?.stop()
        server = null
    }
}
