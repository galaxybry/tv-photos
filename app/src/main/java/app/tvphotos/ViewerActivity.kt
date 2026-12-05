package app.tvphotos

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.media3.common.MediaItem as ExoItem

/** Full-screen photo/video viewer. Left/Right = previous/next, OK = pause. Slideshow mode auto-advances. */
@OptIn(UnstableApi::class)
class ViewerActivity : AppCompatActivity() {
    private lateinit var image: ImageView
    private lateinit var playerView: PlayerView
    private lateinit var info: TextView
    private var player: ExoPlayer? = null

    private var index = 0
    private var slideshow = false
    private var paused = false
    private var timer: Job? = null
    private var hideInfo: Job? = null
    private var items: List<MediaItem> = emptyList()
    private var current: MediaItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_viewer)
        image = findViewById(R.id.viewerImage)
        playerView = findViewById(R.id.viewerPlayer)
        info = findViewById(R.id.viewerInfo)
        index = intent.getIntExtra(EXTRA_INDEX, 0)
        slideshow = intent.getBooleanExtra(EXTRA_SLIDESHOW, false)
        index = savedInstanceState?.getInt(EXTRA_INDEX, index) ?: index
    }

    override fun onStart() {
        super.onStart()
        val p = ExoPlayer.Builder(this).build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && slideshow && !paused) go(+1)
            }
            override fun onPlayerError(error: PlaybackException) {
                flash(getString(R.string.video_error, error.errorCodeName))
                if (slideshow) scheduleNext()
            }
        })
        playerView.player = p
        playerView.useController = false
        player = p
        show()
    }

    override fun onStop() {
        super.onStop()
        timer?.cancel()
        player?.release()
        player = null
        playerView.player = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_INDEX, index)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> { go(+1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { go(-1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { togglePause(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(+10_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-10_000); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> { flashPosition(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun go(delta: Int) {
        if (items.isEmpty()) return
        index = Math.floorMod(index + delta, items.size)
        show()
    }

    private fun seek(ms: Long) {
        val p = player ?: return
        if (current?.isVideo == true) p.seekTo((p.currentPosition + ms).coerceAtLeast(0))
    }

    private fun togglePause() {
        paused = !paused
        val p = player
        if (current?.isVideo == true && p != null) p.playWhenReady = !paused
        if (slideshow) {
            if (paused) timer?.cancel() else if (current?.isVideo != true) scheduleNext()
        }
        flash(getString(if (paused) R.string.paused else R.string.playing))
    }

    /** Loads the item at [index]; refreshes Google's short-lived URLs first when needed. */
    private fun show() {
        timer?.cancel()
        lifecycleScope.launch {
            try {
                val (list, token) = withContext(Dispatchers.IO) {
                    App.instance.items.freshItems() to App.instance.auth.accessToken()
                }
                if (list.isEmpty()) { finish(); return@launch }
                items = list
                index = index.coerceIn(0, list.size - 1)
                val item = list[index]
                current = item
                if (item.isVideo) showVideo(item, token) else showPhoto(item, token)
                if (!slideshow) flashPosition()
            } catch (e: Exception) {
                handleError(e)
                if (slideshow && e !is SignInRequiredException && e !is SessionExpiredException) scheduleNext()
            }
        }
    }

    private fun showPhoto(item: MediaItem, token: String) {
        player?.stop()
        playerView.visibility = View.GONE
        image.visibility = View.VISIBLE
        val size = resources.displayMetrics.let { "=w${maxOf(it.widthPixels, 1280)}-h${maxOf(it.heightPixels, 720)}" }
        Glide.with(this).load(authedUrl(item.baseUrl + size, token)).fitCenter().into(image)
        if (slideshow && !paused) scheduleNext()
    }

    private fun showVideo(item: MediaItem, token: String) {
        val p = player ?: return
        image.visibility = View.GONE
        Glide.with(this).clear(image)
        playerView.visibility = View.VISIBLE
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("Authorization" to "Bearer $token"))
        // "=dv" asks Google Photos for a playable (transcoded) video file.
        val source = ProgressiveMediaSource.Factory(http).createMediaSource(ExoItem.fromUri(item.baseUrl + "=dv"))
        p.setMediaSource(source)
        p.volume = 1f
        p.prepare()
        p.playWhenReady = !paused
    }

    private fun scheduleNext() {
        timer?.cancel()
        timer = lifecycleScope.launch {
            delay(App.instance.items.slideSeconds * 1000L)
            if (!paused) go(+1)
        }
    }

    private fun flashPosition() {
        if (items.isNotEmpty()) flash("${index + 1} / ${items.size}  ${current?.filename.orEmpty()}")
    }

    private fun flash(text: String) {
        info.text = text
        info.visibility = View.VISIBLE
        hideInfo?.cancel()
        hideInfo = lifecycleScope.launch {
            delay(2500)
            info.visibility = View.GONE
        }
    }

    companion object {
        const val EXTRA_INDEX = "index"
        const val EXTRA_SLIDESHOW = "slideshow"
    }
}
