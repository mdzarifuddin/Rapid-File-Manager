package app.filemanagerpro

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import app.filemanagerpro.engine.Kind
import app.filemanagerpro.engine.Listing
import app.filemanagerpro.engine.SortOrder
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Paths

private fun newPlayer(context: Context, type: Int): ExoPlayer = ExoPlayer.Builder(context)
    // Pauses for calls and other apps, and when headphones are pulled out.
    .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(type).build(), true)
    .setHandleAudioBecomingNoisy(true)
    .build()

/** Keeps music playing while other apps are open. Runs only while something is playing. */
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val player = newPlayer(this, C.AUDIO_CONTENT_TYPE_MUSIC).apply { setWakeMode(C.WAKE_MODE_LOCAL) }
        session = MediaSession.Builder(this, player).build()
    }

    /** Only this app and the phone's own controls. */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

/** Plays a video or a song, followed by the others in its folder. */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private lateinit var view: PlayerView
    private lateinit var title: TextView

    /** Videos, and anything from the vault or an archive, play here and stop with the screen. */
    private var own: ExoPlayer? = null
    private var connecting: ListenableFuture<MediaController>? = null

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) = showTitle(item)

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width == 0 || size.height == 0) return
            requestedOrientation = if (size.width * size.pixelWidthHeightRatio > size.height) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            view.setCustomErrorMessage("This file can't be played here. Hold it in the file list and choose Open with another app")
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) view.setCustomErrorMessage(null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        val path = intent.getStringExtra(PATH) ?: return finish()
        val isVideo = Kind.of(File(path).extension.lowercase()) == Kind.VIDEO
        build(isVideo)
        if (isVideo || path.startsWith(cacheDir.path)) {
            val player = newPlayer(this, if (isVideo) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC)
            own = player
            attach(player, path, savedInstanceState)
        } else {
            val token = SessionToken(this, ComponentName(this, MusicService::class.java))
            connecting = MediaController.Builder(this, token).buildAsync().also { future ->
                future.addListener({
                    if (!future.isCancelled && !isDestroyed) runCatching { attach(future.get(), path, savedInstanceState) }.onFailure { finish() }
                }, ContextCompat.getMainExecutor(this))
            }
        }
    }

    private fun attach(player: Player, path: String, state: Bundle?) {
        player.addListener(listener)
        view.player = player
        // Coming back to a song that is already playing must not start it again.
        if (player.currentMediaItem?.mediaId == path && player.playbackState != Player.STATE_ENDED) {
            showTitle(player.currentMediaItem)
            player.play()
            return
        }
        lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { together(path) }
            // Bundle.getInt answers 0 for a missing key, so only a bundle that was really saved counts.
            val saved = state?.takeIf { it.containsKey(INDEX) }
            val index = (saved?.getInt(INDEX) ?: files.indexOf(path)).coerceIn(files.indices)
            player.setMediaItems(files.map(::item), index, saved?.getLong(POSITION) ?: 0)
            player.prepare()
            player.playWhenReady = saved?.getBoolean(PLAYING) ?: true
        }
    }

    /** All files of the same kind in the folder, in the order of their names. */
    private fun together(path: String): List<String> {
        val file = Paths.get(path)
        val kind = Kind.of(path.substringAfterLast('.').lowercase())
        val files = try {
            Listing.sort(Listing.list(file.parent, showHidden = false), SortOrder()).filter { Kind.of(it.extension) == kind }.map { it.path }
        } catch (_: IOException) {
            emptyList()
        }
        return if (path in files) files.take(MOST).let { if (path in it) it else listOf(path) } else listOf(path)
    }

    private fun item(path: String) = MediaItem.Builder()
        .setMediaId(path)
        .setUri(Uri.fromFile(File(path)))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(File(path).nameWithoutExtension).build())
        .build()

    private fun showTitle(item: MediaItem?) {
        title.text = item?.mediaMetadata?.title ?: ""
    }

    private fun build(isVideo: Boolean) {
        val dp = resources.displayMetrics.density
        view = PlayerView(this).apply {
            setBackgroundColor(if (isVideo) Color.BLACK else 0xFF14233B.toInt())
            setShowSubtitleButton(isVideo)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            if (!isVideo) {
                setShutterBackgroundColor(0xFF14233B.toInt())
                defaultArtwork = ContextCompat.getDrawable(context, R.drawable.music_cover)
                controllerShowTimeoutMs = 0
                controllerHideOnTouch = false
                showController()
            }
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            maxLines = if (isVideo) 1 else 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (14 * dp).toInt())
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val root = FrameLayout(this)
        root.addView(view, MATCH_PARENT, MATCH_PARENT)
        root.addView(title, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            // Full size even while the bars are hidden, so that nothing jumps when they come back.
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            title.translationY = bars.top.toFloat()
            title.setPadding((20 * dp).toInt() + bars.left, title.paddingTop, (20 * dp).toInt() + bars.right, title.paddingBottom)
            view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_controller)?.run {
                setPadding(bars.left, 0, bars.right, bars.bottom)
                clipToPadding = false
            }
            // The buttons stay clear of the bars, but the shade behind them covers the whole screen.
            view.findViewById<View>(androidx.media3.ui.R.id.exo_controls_background)?.let { shade ->
                if (!isVideo) shade.setBackgroundColor(Color.TRANSPARENT)
                (shade.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(-bars.left, 0, -bars.right, -bars.bottom)
                shade.requestLayout()
            }
            insets
        }
        if (!isVideo) return
        val bars = WindowCompat.getInsetsController(window, root)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            title.visibility = visibility
            if (visibility == View.VISIBLE) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        own?.takeIf { it.mediaItemCount > 0 }?.let {
            outState.putInt(INDEX, it.currentMediaItemIndex)
            outState.putLong(POSITION, it.currentPosition)
            outState.putBoolean(PLAYING, false)
        }
    }

    override fun onStop() {
        own?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        if (::view.isInitialized) {
            view.player?.removeListener(listener)
            view.player = null
        }
        own?.release()
        connecting?.let(MediaController::releaseFuture)
        super.onDestroy()
    }

    companion object {
        private const val PATH = "path"
        private const val INDEX = "index"
        private const val POSITION = "position"
        private const val PLAYING = "playing"
        private const val MOST = 1000

        fun canPlay(kind: Kind?) = kind == Kind.VIDEO || kind == Kind.AUDIO

        fun open(context: Context, path: String) = context.startActivity(Intent(context, PlayerActivity::class.java).putExtra(PATH, path))
    }
}
