package app.tvphotos

import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows a QR code that opens the Google Photos picker on the phone, then waits for the selection. */
class PickActivity : AppCompatActivity() {
    private val api get() = App.instance.items.api

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pick)
        val addMore = intent.getBooleanExtra(EXTRA_ADD, false)
        val qr = findViewById<ImageView>(R.id.pickQr)
        val text = findViewById<TextView>(R.id.pickText)
        text.setText(R.string.loading)

        lifecycleScope.launch {
            try {
                var session = withContext(Dispatchers.IO) { api.createSession() }
                qr.setImageBitmap(Qr.bitmap(session.pickerUri))
                text.text = getString(R.string.pick_instructions, session.pickerUri)
                val deadline = System.currentTimeMillis() + session.timeoutMs
                while (!session.mediaItemsSet) {
                    if (System.currentTimeMillis() > deadline) {
                        text.setText(R.string.pick_timeout)
                        withContext(Dispatchers.IO) { api.deleteSession(session.id) }
                        return@launch
                    }
                    delay(session.pollIntervalMs.coerceIn(1_000, 30_000))
                    val id = session.id
                    session = withContext(Dispatchers.IO) { api.getSession(id) }
                }
                qr.setImageDrawable(null)
                text.setText(R.string.loading_items)
                val items = withContext(Dispatchers.IO) { api.listMediaItems(session.id) }
                val store = App.instance.items
                if (addMore) {
                    val added = withContext(Dispatchers.IO) { store.append(session.id, items) }
                    val skipped = items.size - added
                    Toast.makeText(
                        this@PickActivity,
                        if (skipped > 0) getString(R.string.added_with_dupes, added, skipped) else getString(R.string.added, added),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    store.replace(session.id, items)
                }
                startActivity(Intent(this@PickActivity, GridActivity::class.java))
                finish()
            } catch (e: Exception) {
                text.text = e.message
                handleError(e)
            }
        }
    }

    companion object {
        const val EXTRA_ADD = "add_more"
    }
}
