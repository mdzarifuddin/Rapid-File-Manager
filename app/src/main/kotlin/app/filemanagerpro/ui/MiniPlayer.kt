package app.filemanagerpro.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import app.filemanagerpro.CLOSE_COMMAND
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.filemanagerpro.R
import app.filemanagerpro.engine.Kind
import kotlinx.coroutines.delay

/**
 * What keeps playing after the player was left: a small video or the song, with play, next and close.
 * Tapping it goes back to the full player.
 */
@OptIn(UnstableApi::class)
@Composable
fun MiniPlayer(player: Player, onOpen: (String) -> Unit) {
    // Any change in the player redraws the bar.
    var tick by remember { mutableIntStateOf(0) }
    // The full player, closing, takes the picture away from the session; this brings it back here.
    var lostPicture by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                tick++
            }

            override fun onSurfaceSizeChanged(width: Int, height: Int) {
                if (width == 0 && height == 0) lostPicture++
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(player) {
        while (true) {
            progress = player.duration.takeIf { it > 0 }?.let { (player.currentPosition.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
            delay(500)
        }
    }
    tick.let { }
    val item = player.currentMediaItem
    if (item == null || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) return
    val path = item.mediaId
    val isVideo = Kind.of(path.substringAfterLast('.', "").lowercase()) == Kind.VIDEO
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
        Column(Modifier.navigationBarsPadding()) {
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().height(2.dp), drawStopIndicator = {}, gapSize = 0.dp)
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Open player") { onOpen(path) }.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(if (isVideo) 96.dp else 48.dp, 54.dp).clip(RoundedCornerShape(8.dp)).background(if (isVideo) Color.Black else MaterialTheme.colorScheme.primaryContainer),
                    Alignment.Center,
                ) {
                    if (isVideo) {
                        AndroidView(
                            { context ->
                                PlayerView(context).apply {
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                                }
                            },
                            Modifier.fillMaxSize(),
                            update = {
                                if (it.tag != lostPicture) {
                                    it.tag = lostPicture
                                    it.player = null
                                }
                                it.player = player
                            },
                            onRelease = { it.player = null },
                        )
                    } else {
                        Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(26.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                Text(
                    item.mediaMetadata.title?.toString() ?: path.substringAfterLast('/'),
                    Modifier.weight(1f).padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton({ if (player.isPlaying) player.pause() else player.play() }) {
                    Icon(painterResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play), if (player.isPlaying) "Pause" else "Play", Modifier.size(26.dp))
                }
                if (player.hasNextMediaItem()) {
                    IconButton(player::seekToNextMediaItem) { Icon(painterResource(R.drawable.ic_skip_next), "Next", Modifier.size(24.dp)) }
                }
                IconButton({
                    // Ends it everywhere: the music, the notification and the service behind them.
                    if (player is MediaController) player.sendCustomCommand(SessionCommand(CLOSE_COMMAND, Bundle.EMPTY), Bundle.EMPTY)
                    else {
                        player.stop()
                        player.clearMediaItems()
                    }
                }) { Icon(painterResource(R.drawable.ic_close), "Close", Modifier.size(22.dp)) }
                Box(Modifier.width(4.dp))
            }
        }
    }
}
