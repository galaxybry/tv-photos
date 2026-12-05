package app.tvphotos

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GridActivity : AppCompatActivity() {
    private lateinit var grid: RecyclerView
    private var items: List<MediaItem> = emptyList()
    private var token: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_grid)
        grid = findViewById(R.id.grid)
        grid.layoutManager = GridLayoutManager(this, 5)
        findViewById<Button>(R.id.gridSlideshow).setOnClickListener {
            startActivity(Intent(this, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_SLIDESHOW, true))
        }
        findViewById<Button>(R.id.gridAdd).setOnClickListener {
            startActivity(Intent(this, PickActivity::class.java).putExtra(PickActivity.EXTRA_ADD, true))
            finish()
        }
        findViewById<Button>(R.id.gridPick).setOnClickListener {
            startActivity(Intent(this, PickActivity::class.java))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        val title = findViewById<TextView>(R.id.gridTitle)
        lifecycleScope.launch {
            try {
                val (list, tok) = withContext(Dispatchers.IO) {
                    App.instance.items.freshItems() to App.instance.auth.accessToken()
                }
                title.text = getString(R.string.status_items, list.size)
                App.instance.items.droppedNotice.takeIf { it > 0 }?.let {
                    App.instance.items.droppedNotice = 0
                    android.widget.Toast.makeText(this@GridActivity, getString(R.string.dropped, it), android.widget.Toast.LENGTH_LONG).show()
                }
                val changed = list != items || tok != token
                items = list
                token = tok
                if (changed) {
                    val focused = grid.findFocus()?.let { grid.findContainingViewHolder(it)?.bindingAdapterPosition } ?: 0
                    grid.adapter = Adapter()
                    grid.post { grid.scrollToPosition(focused); grid.findViewHolderForAdapterPosition(focused)?.itemView?.requestFocus() }
                }
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    private inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.thumb)
        val play: View = v.findViewById(R.id.playBadge)
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_thumb, parent, false))

        override fun onBindViewHolder(h: Holder, position: Int) {
            val item = items[position]
            h.play.visibility = if (item.isVideo) View.VISIBLE else View.GONE
            Glide.with(h.image).load(authedUrl(item.baseUrl + "=w400-h400-c", token)).centerCrop().into(h.image)
            h.itemView.setOnClickListener {
                startActivity(
                    Intent(this@GridActivity, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_INDEX, position)
                )
            }
            h.itemView.setOnFocusChangeListener { v, has ->
                v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(120).start()
            }
        }
    }
}
