package app.filemanagerpro

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.text.format.Formatter
import android.util.Rational
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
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
import androidx.media3.common.util.RepeatModeUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import app.filemanagerpro.engine.Kind
import app.filemanagerpro.engine.Listing
import app.filemanagerpro.engine.SortOrder
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.io.IOException
import java.nio.file.Paths
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun newPlayer(context: Context, type: Int): ExoPlayer = ExoPlayer.Builder(context)
    // Pauses for calls and other apps, and when headphones are pulled out.
    .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(type).build(), true)
    .setHandleAudioBecomingNoisy(true)
    .build()

internal const val CLOSE_COMMAND = "close"

/** Keeps music and videos playing after their screen is left. Runs only while something is playing. */
class MusicService : MediaSessionService() {
    companion object {
        /** Opens the video that plays now in a [FloatingWindow]. */
        const val FLOAT = "app.filemanagerpro.FLOAT"
    }

    private var session: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val player = newPlayer(this, C.AUDIO_CONTENT_TYPE_MUSIC).apply { setWakeMode(C.WAKE_MODE_LOCAL) }
        val close = SessionCommand(CLOSE_COMMAND, Bundle.EMPTY)
        session = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(close).build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
                }

                override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    if (command.customAction == CLOSE_COMMAND) close()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            // A close button in the notification, so it never has to stay there.
            .setMediaButtonPreferences(
                listOf(CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(R.drawable.ic_close).setDisplayName("Close").setSessionCommand(close).build()),
            )
            .build()
    }

    private fun close() {
        FloatingWindow.window?.remove()
        session?.player?.run {
            stop()
            clearMediaItems()
        }
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == FLOAT) {
            val player = session?.player
            if (player != null && FloatingWindow.window == null && FloatingWindow.allowed(this)) {
                FloatingWindow(this, player) { close() }.also { FloatingWindow.window = it }.show()
            }
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** Only this app and the phone's own controls. */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    /** Swiping the app away stops what is paused; what is playing carries on, as with any music app. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // The floating window stays when the app is swiped away; it has its own close button.
        if (FloatingWindow.window != null) return
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        FloatingWindow.window?.remove()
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
    /** The title with the video's own buttons beside it: floating window, rotate, lock. */
    private lateinit var header: LinearLayout
    private lateinit var unlock: ImageButton
    private var locked = false
    /** What this screen shows. The view lets go of it while the screen is hidden. */
    private var playing: Player? = null
    /** Some phones (Android Go, low memory) have no picture-in-picture, and asking for it there throws. */
    private val canPip by lazy { !isPrivate && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    /** Speed with − and +, over the picture so the change can be watched. */
    private lateinit var speedPanel: LinearLayout
    private lateinit var speedLabel: TextView
    private var speedButton: TextView? = null
    private lateinit var path: String

    /** Anything from the vault or an archive plays here and stops with the screen, so it never outlives the vault. */
    private var own: ExoPlayer? = null
    private var isVideo = false
    private var isPrivate = false
    private lateinit var hint: TextView
    private val positions by lazy { getSharedPreferences("positions", MODE_PRIVATE) }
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
            // A finished video starts from the beginning next time.
            if (state == Player.STATE_ENDED) playing?.currentMediaItem?.mediaId?.let { positions.edit { remove(it) } }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) remember()
            if (Build.VERSION.SDK_INT >= 31 && isVideo && canPip) runCatching { setPictureInPictureParams(pipParams(isPlaying)) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        path = intent.getStringExtra(PATH) ?: return finish()
        isVideo = if (intent.hasExtra(AS_VIDEO)) intent.getBooleanExtra(AS_VIDEO, false) else Kind.of(File(path).extension.lowercase()) == Kind.VIDEO
        isPrivate = path.startsWith(cacheDir.path)
        build(isVideo)
        if (isPrivate) {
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
        playing = player
        player.addListener(listener)
        view.player = player
        // Coming back to a song that is already playing must not start it again.
        if (player.currentMediaItem?.mediaId == path && player.playbackState != Player.STATE_ENDED) {
            showTitle(player.currentMediaItem)
            player.play()
            return
        }
        lifecycleScope.launch {
            // A file opened as something it isn't named as plays alone: its neighbours share no kind with it.
            val files = if (intent.hasExtra(AS_VIDEO)) listOf(path) else withContext(Dispatchers.IO) { together(path) }
            // Bundle.getInt answers 0 for a missing key, so only a bundle that was really saved counts.
            val saved = state?.takeIf { it.containsKey(INDEX) }
            val index = (saved?.getInt(INDEX) ?: files.indexOf(path)).coerceIn(files.indices)
            // A long video carries on where it was left last time.
            val resume = if (saved == null && isVideo) positions.getLong(files[index], 0) else 0
            player.setMediaItems(files.map(::item), index, saved?.getLong(POSITION) ?: resume)
            if (resume > 0) flash("Resumed at ${clock(resume)}")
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
            // Speed and audio tracks are under the settings button; songs also get shuffle and repeat.
            setShowShuffleButton(!isVideo)
            setRepeatToggleModes(RepeatModeUtil.REPEAT_TOGGLE_MODE_ONE or RepeatModeUtil.REPEAT_TOGGLE_MODE_ALL)
            setShowNextButton(true)
            setShowPreviousButton(true)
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
        hint = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 22 * dp; setColor(0xAA000000.toInt()) }
            visibility = View.GONE
        }
        header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        fun button(icon: Int, label: String, onClick: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = label
            tooltipText = label
            setColorFilter(Color.WHITE)
            setBackgroundResource(TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }.resourceId)
            setOnClickListener { onClick() }
        }
        val size = (48 * dp).toInt()
        if (isVideo) {
            if (!isPrivate) header.addView(button(R.drawable.ic_picture_in_picture, "Floating window") { float() }, size, size)
            header.addView(button(R.drawable.ic_screen_rotation, "Rotate") { rotate() }, size, size)
            header.addView(button(R.drawable.ic_lock, "Lock screen") { lock(true) }, size, size)
        }
        speedButton = if (isVideo) TextView(this).apply {
            text = "1x"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            contentDescription = "Playback speed"
            setBackgroundResource(TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }.resourceId)
            setOnClickListener { toggleSpeed() }
        } else null
        speedButton?.let { header.addView(it, (52 * dp).toInt(), size) }
        lateinit var moreButton: ImageButton
        moreButton = button(R.drawable.ic_more_vert, "More") { more(moreButton) }
        header.addView(moreButton, size, size)
        speedLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            minWidth = (84 * dp).toInt()
            contentDescription = "Speed. Tap for normal speed"
            setBackgroundResource(TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }.resourceId)
            setOnClickListener { setSpeed(1f) }
        }
        fun step(label: String, description: String, onClick: () -> Unit) = TextView(this).apply {
            text = label
            contentDescription = description
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            setBackgroundResource(TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }.resourceId)
            setOnClickListener { onClick() }
        }
        speedPanel = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            background = GradientDrawable().apply { cornerRadius = 28 * dp; setColor(0xCC000000.toInt()) }
            addView(step("−", "Slower") { setSpeed(speed() - SPEED_STEP) }, size, size)
            addView(speedLabel, WRAP_CONTENT, size)
            addView(step("+", "Faster") { setSpeed(speed() + SPEED_STEP) }, size, size)
            visibility = View.GONE
        }
        unlock = button(R.drawable.ic_lock_open, "Unlock screen") { lock(false) }.apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xAA000000.toInt()) }
            visibility = View.GONE
        }
        val root = FrameLayout(this)
        root.addView(view, MATCH_PARENT, MATCH_PARENT)
        root.addView(header, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
        root.addView(speedPanel, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(unlock, FrameLayout.LayoutParams((56 * dp).toInt(), (56 * dp).toInt(), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = (24 * dp).toInt() })
        root.addView(hint, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            // Full size even while the bars are hidden, so that nothing jumps when they come back.
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            header.translationY = bars.top.toFloat()
            speedPanel.translationY = bars.top + 64 * dp
            header.setPadding(bars.left, 0, (8 * dp).toInt() + bars.right, 0)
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
        gestures()
        val bars = WindowCompat.getInsetsController(window, root)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            header.visibility = if (locked) View.GONE else visibility
            if (visibility == View.VISIBLE) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
        })
    }

    /**
     * Double tap the left or right half to go 10 seconds back or forward. Swipe up and down on the
     * right half for the volume, on the left half for the brightness of this screen.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun gestures() {
        val audio = getSystemService(AudioManager::class.java)
        var mode = 0
        var start = 0f
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val player = view.player ?: return false
                val forward = e.x > view.width / 2
                player.seekTo((player.currentPosition + if (forward) SKIP_MS else -SKIP_MS).coerceAtLeast(0))
                flash(if (forward) "+10 s" else "−10 s")
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (e1 == null) return false
                // The seek bar and the system's own edge gestures keep working.
                if (e1.y < view.height * 0.12f || e1.y > view.height * 0.8f) return false
                val moved = e1.y - e2.y
                if (mode == 0) {
                    if (abs(moved) < 24 * resources.displayMetrics.density || abs(e2.x - e1.x) > abs(moved)) return false
                    mode = if (e1.x > view.width / 2) VOLUME else BRIGHTNESS
                    start = if (mode == VOLUME) {
                        audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    } else {
                        window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                    }
                }
                val level = (start + moved / (view.height * 0.7f)).coerceIn(0f, 1f)
                if (mode == VOLUME) {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt(), 0)
                    flash("Volume ${(level * 100).roundToInt()}%")
                } else {
                    window.attributes = window.attributes.apply { screenBrightness = level.coerceAtLeast(0.02f) }
                    flash("Brightness ${(level * 100).roundToInt()}%")
                }
                return true
            }
        })
        view.setOnTouchListener { _, event ->
            // Locked: touches only bring up the unlock button, so a pocket or a child cannot stop the video.
            if (locked) {
                if (event.actionMasked == MotionEvent.ACTION_UP) showUnlock()
                return@setOnTouchListener true
            }
            if (event.actionMasked == MotionEvent.ACTION_DOWN) mode = 0
            detector.onTouchEvent(event) && event.actionMasked != MotionEvent.ACTION_DOWN
        }
    }

    private fun speed() = view.player?.playbackParameters?.speed ?: 1f

    private fun setSpeed(value: Float) {
        val player = view.player ?: return
        val speed = (Math.round(value / SPEED_STEP) * SPEED_STEP).coerceIn(MIN_SPEED, MAX_SPEED)
        player.setPlaybackSpeed(speed)
        showSpeed(speed)
        keepSpeedPanel()
    }

    private val hideSpeed = Runnable { speedPanel.visibility = View.GONE }

    /** The panel goes away on its own a little after the last change. */
    private fun keepSpeedPanel() {
        speedPanel.removeCallbacks(hideSpeed)
        speedPanel.postDelayed(hideSpeed, 3000)
    }

    private fun showSpeed(speed: Float) {
        val text = "%sx".format(if (speed % 1f == 0f) speed.toInt().toString() else "%.2f".format(speed).trimEnd('0'))
        speedLabel.text = text
        speedButton?.text = text
    }

    private fun toggleSpeed() {
        showSpeed(speed())
        speedPanel.visibility = if (speedPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (speedPanel.visibility == View.VISIBLE) keepSpeedPanel()
    }

    private fun more(anchor: View) {
        val file = File(path)
        PopupMenu(this, anchor).apply {
            if (!isVideo) menu.add("Speed").setOnMenuItemClickListener { toggleSpeed(); true }
            if (!isPrivate) {
                menu.add("Share").setOnMenuItemClickListener { share(file); true }
                menu.add("Open with").setOnMenuItemClickListener { openElsewhere(file); true }
            }
            menu.add("Details").setOnMenuItemClickListener { details(file); true }
            show()
        }
    }

    private fun uriOf(file: File) = FileProvider.getUriForFile(this, "$packageName.files", file)

    private fun typeOf(file: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: if (isVideo) "video/*" else "audio/*"

    private fun share(file: File) {
        val intent = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uriOf(file)).setType(typeOf(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, uriOf(file))
        startActivity(Intent.createChooser(intent, null))
    }

    private fun openElsewhere(file: File) {
        view.player?.pause()
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uriOf(file), typeOf(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(intent, null)) }
    }

    private fun details(file: File) {
        val player = view.player
        val rows = buildList {
            add("Name" to file.name)
            if (!isPrivate) add("Folder" to (file.parent ?: ""))
            add("Size" to Formatter.formatFileSize(this@PlayerActivity, file.length()))
            player?.duration?.takeIf { it > 0 }?.let { add("Length" to clock(it)) }
            player?.videoSize?.takeIf { it.width > 0 }?.let { add("Resolution" to "${it.width} × ${it.height}") }
            add("Type" to typeOf(file))
            add("Changed" to DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(file.lastModified())))
        }
        AlertDialog.Builder(this)
            .setTitle("Details")
            .setMessage(rows.joinToString("\n\n") { (k, v) -> "$k\n$v" })
            .setPositiveButton("Close", null)
            .show()
    }

    private val hideUnlock = Runnable { unlock.visibility = View.GONE }

    private fun showUnlock() {
        unlock.visibility = View.VISIBLE
        unlock.removeCallbacks(hideUnlock)
        unlock.postDelayed(hideUnlock, 3500)
    }

    private fun lock(on: Boolean) {
        locked = on
        if (on) {
            view.hideController()
            view.useController = false
            header.visibility = View.GONE
            speedPanel.visibility = View.GONE
            flash("Screen locked")
            showUnlock()
        } else {
            unlock.visibility = View.GONE
            view.useController = true
            view.showController()
        }
    }

    /** Turns the video the other way, then stays there until turned again. */
    private fun rotate() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private val hideHint = Runnable { hint.visibility = View.GONE }

    private fun flash(text: String) {
        hint.text = text
        hint.visibility = View.VISIBLE
        hint.removeCallbacks(hideHint)
        hint.postDelayed(hideHint, 900)
    }

    /** Where a long video was left, so it can carry on from there. */
    private fun remember() {
        val player = view.player ?: return
        val id = player.currentMediaItem?.mediaId ?: return
        if (!isVideo || isPrivate) return
        val at = player.currentPosition
        val length = player.duration
        positions.edit {
            if (length > RESUME_MIN_MS && at > 5_000 && at < length - 10_000) putLong(id, at) else remove(id)
        }
    }

    /** Our own window, which can be resized; it needs "Display over other apps", else the phone's window. */
    private fun float() {
        if (FloatingWindow.allowed(this)) {
            view.player = null
            startService(Intent(this, MusicService::class.java).setAction(MusicService.FLOAT))
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Floating window")
            .setMessage("To move and resize the window freely, allow Rapid File Manager to display over other apps.")
            .setPositiveButton("Allow") { _, _ ->
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            }
            .apply { if (canPip) setNeutralButton("Small window") { _, _ -> runCatching { enterPictureInPictureMode(pipParams(false)) } } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Ends playback for good: the floating window's close button, or swiping it away. */
    private fun closePlayback() {
        val player = view.player
        if (player is MediaController) player.sendCustomCommand(SessionCommand(CLOSE_COMMAND, Bundle.EMPTY), Bundle.EMPTY)
        else player?.stop()
    }

    @RequiresApi(26)
    private fun pipParams(autoEnter: Boolean): PictureInPictureParams {
        val size = view.player?.videoSize
        val builder = PictureInPictureParams.Builder()
        if (size != null && size.width > 0 && size.height > 0) {
            val ratio = (size.width * size.pixelWidthHeightRatio / size.height).coerceIn(0.42f, 2.39f)
            builder.setAspectRatio(Rational((ratio * 1000).roundToInt(), 1000))
        }
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(autoEnter)
        return builder.build()
    }

    /** Leaving with the home button turns a playing video into a small window over other apps. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && isVideo && canPip && view.player?.isPlaying == true) {
            runCatching { enterPictureInPictureMode(pipParams(true)) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            view.useController = false
            header.visibility = View.GONE
            unlock.visibility = View.GONE
            speedPanel.visibility = View.GONE
        } else if (locked) {
            lock(true)
        } else {
            view.useController = true
            header.visibility = View.VISIBLE
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        own?.takeIf { it.mediaItemCount > 0 }?.let {
            outState.putInt(INDEX, it.currentMediaItemIndex)
            outState.putLong(POSITION, it.currentPosition)
            outState.putBoolean(PLAYING, false)
        }
    }

    override fun onStart() {
        super.onStart()
        open++
        // One video window at a time: the full screen replaces the floating one.
        FloatingWindow.window?.remove()
        playing?.let { view.player = it }
    }

    override fun onStop() {
        // Stopped while in the phone's floating window means that window was closed.
        if (isInPictureInPictureMode) {
            closePlayback()
            finish()
        }
        remember()
        own?.pause()
        // Let go of the picture before the small player takes it, or closing later would take it from there.
        if (::view.isInitialized) view.player = null
        open--
        super.onStop()
    }

    override fun onDestroy() {
        if (::view.isInitialized) {
            playing?.removeListener(listener)
            view.player = null
        }
        own?.release()
        connecting?.let(MediaController::releaseFuture)
        super.onDestroy()
    }

    companion object {
        /** True while this screen or its floating window shows, so the app's small player stays out of the way. */
        private var open by mutableIntStateOf(0)
        val onScreen get() = open > 0

        private const val PATH = "path"
        private const val INDEX = "index"
        private const val POSITION = "position"
        private const val PLAYING = "playing"
        private const val MOST = 1000
        private const val SKIP_MS = 10_000L
        private const val RESUME_MIN_MS = 60_000L
        private const val VOLUME = 1
        private const val BRIGHTNESS = 2

        fun clock(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        fun canPlay(kind: Kind?) = kind == Kind.VIDEO || kind == Kind.AUDIO

        private const val AS_VIDEO = "asVideo"
        private const val SPEED_STEP = 0.05f
        private const val MIN_SPEED = 0.25f
        private const val MAX_SPEED = 4f

        /** [asVideo] overrides what the file name says, for "Open as". */
        fun open(context: Context, path: String, asVideo: Boolean? = null) = context.startActivity(
            Intent(context, PlayerActivity::class.java).putExtra(PATH, path).apply {
                if (asVideo != null) putExtra(AS_VIDEO, asVideo)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}
