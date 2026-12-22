package app.filemanagerpro

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A video window over other apps: drag it to move, pull any edge or corner or pinch to resize.
 * The phone's own picture-in-picture window can't be resized on many phones.
 * It lives in [MusicService], which keeps the app alive while it plays.
 */
@OptIn(UnstableApi::class)
class FloatingWindow(private val service: Service, private val player: Player, private val onClose: () -> Unit) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val screenWidth get() = service.resources.displayMetrics.widthPixels
    private val screenHeight get() = service.resources.displayMetrics.heightPixels
    private var ratio = 16f / 9f
    private val root = FrameLayout(service)
    private val video = PlayerView(service)
    private val controls = FrameLayout(service)
    private val playPause = ImageButton(service)
    private val params = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }
    private val hide = Runnable { controls.visibility = View.GONE }

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                ratio = (videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height).coerceIn(0.5f, 2.4f)
            }
        }

        // The full player, closing, takes the picture away from the session; take it back.
        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            if (width == 0 && height == 0) root.post { video.player = null; video.player = player }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_IDLE && player.mediaItemCount == 0) close(stop = false)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        showing = true
        val size = player.videoSize
        if (size.width > 0 && size.height > 0) ratio = (size.width * size.pixelWidthHeightRatio / size.height).coerceIn(0.5f, 2.4f)
        // A portrait video gets a narrow window, never one taller than about 40% of the screen.
        params.width = minOf(minOf(screenWidth, screenHeight) * 0.62f, screenHeight * 0.4f * ratio).roundToInt()
        params.height = (params.width / ratio).roundToInt()
        params.x = screenWidth - params.width - (12 * density).roundToInt()
        params.y = (screenHeight * 0.92f).roundToInt() - params.height

        root.setBackgroundColor(Color.BLACK)
        root.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, 12 * density)
        }
        root.clipToOutline = true
        video.useController = false
        video.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        video.setShutterBackgroundColor(Color.BLACK)
        video.player = player
        root.addView(video, FrameLayout.LayoutParams(-1, -1))

        // A thin frame while the buttons show, a hint that the edges can be pulled.
        controls.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0x66000000)
            setStroke((2 * density).roundToInt(), 0xCCFFFFFF.toInt())
            cornerRadius = 12 * density
        }
        val button = (40 * density).roundToInt()
        val margin = (10 * density).roundToInt()
        fun add(icon: Int, label: String, gravity: Int, onClick: () -> Unit) = ImageButton(service).apply {
            setImageResource(icon)
            contentDescription = label
            setColorFilter(Color.WHITE)
            background = null
            setOnClickListener { onClick(); showControls() }
            controls.addView(this, FrameLayout.LayoutParams(button, button, gravity).apply { setMargins(margin, margin, margin, margin) })
        }
        add(R.drawable.ic_open_in_new, "Full screen", Gravity.TOP or Gravity.START) { expand() }
        add(R.drawable.ic_close, "Close", Gravity.TOP or Gravity.END) { close(stop = true) }
        playPause.apply {
            setImageResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            contentDescription = "Play or pause"
            setColorFilter(Color.WHITE)
            background = null
            setOnClickListener {
                when {
                    player.isPlaying -> player.pause()
                    // A finished video starts over.
                    player.playbackState == Player.STATE_ENDED -> { player.seekTo(0); player.play() }
                    else -> player.play()
                }
                showControls()
            }
        }
        controls.addView(playPause, FrameLayout.LayoutParams(button + button / 2, button + button / 2, Gravity.CENTER))
        root.addView(controls, FrameLayout.LayoutParams(-1, -1))
        controls.visibility = View.GONE

        // Two fingers resize, one finger moves, a tap shows the buttons.
        val scale = ScaleGestureDetector(service, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                scaleBy(detector.scaleFactor)
                return true
            }
        })
        // Tap-then-drag would otherwise also scale, fighting the edge being pulled.
        scale.isQuickScaleEnabled = false
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        // A finger that lands near an edge pulls that edge; the opposite side stays where it is.
        val edge = 32 * density
        var downX = 0f
        var downY = 0f
        var fromX = 0
        var fromY = 0
        var fromWidth = 0
        var fromHeight = 0
        var left = false
        var right = false
        var top = false
        var bottom = false
        var moved = false
        var pinched = false
        val touch = View.OnTouchListener { _, e ->
            scale.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; fromX = params.x; fromY = params.y
                    fromWidth = params.width; fromHeight = params.height
                    left = e.x < edge; right = e.x > root.width - edge
                    top = e.y < edge; bottom = e.y > root.height - edge
                    moved = false; pinched = false
                    root.removeCallbacks(hide)
                }
                MotionEvent.ACTION_POINTER_DOWN -> pinched = true
                MotionEvent.ACTION_MOVE -> if (!pinched && e.pointerCount == 1) {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (moved || abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        if (left || right || top || bottom) {
                            // Each edge on its own, so the window can be any shape; the video fits inside.
                            val small = (100 * density).roundToInt()
                            if (left || right) {
                                val width = (fromWidth + if (right) dx else -dx).roundToInt().coerceIn(small, screenWidth)
                                params.width = width
                                params.x = if (left) fromX + fromWidth - width else fromX
                            }
                            if (top || bottom) {
                                val height = (fromHeight + if (bottom) dy else -dy).roundToInt().coerceIn(small, screenHeight)
                                params.height = height
                                params.y = if (top) fromY + fromHeight - height else fromY
                            }
                            update()
                        } else {
                            params.x = (fromX + dx).roundToInt().coerceIn(-params.width / 2, screenWidth - params.width / 2)
                            params.y = (fromY + dy).roundToInt().coerceIn(0, screenHeight - params.height / 2)
                            update()
                        }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved && !pinched) {
                    if (controls.visibility == View.VISIBLE) hide.run() else showControls()
                } else if (controls.visibility == View.VISIBLE) showControls()
            }
            true
        }
        root.setOnTouchListener(touch)
        controls.setOnTouchListener(touch)

        player.addListener(listener)
        windows.addView(root, params)
    }

    private fun showControls() {
        controls.visibility = View.VISIBLE
        root.removeCallbacks(hide)
        root.postDelayed(hide, 3000)
    }

    /** Pinching: both sides grow or shrink together, around the middle. */
    private fun scaleBy(factor: Float) {
        val small = (100 * density).roundToInt()
        val width = (params.width * factor).roundToInt().coerceIn(small, screenWidth)
        val height = (params.height * factor).roundToInt().coerceIn(small, screenHeight)
        params.x += (params.width - width) / 2
        params.y += (params.height - height) / 2
        params.width = width
        params.height = height
        update()
    }

    private fun update() {
        if (root.isAttachedToWindow) windows.updateViewLayout(root, params)
    }

    private fun expand() {
        val path = player.currentMediaItem?.mediaId
        remove()
        if (path != null) PlayerActivity.open(service, path)
    }

    /** [stop]: the window's own close button, which ends playback too. */
    fun close(stop: Boolean) {
        remove()
        if (stop) onClose()
    }

    fun remove() {
        if (!showing && !root.isAttachedToWindow) return
        player.removeListener(listener)
        root.removeCallbacks(hide)
        video.player = null
        if (root.isAttachedToWindow) runCatching { windows.removeView(root) }
        showing = false
        window = null
    }

    companion object {
        /** True while a window shows, so the app's small player stays out of the way. */
        var showing by mutableStateOf(false)
            private set

        internal var window: FloatingWindow? = null

        fun allowed(service: android.content.Context) = Settings.canDrawOverlays(service)
    }
}
