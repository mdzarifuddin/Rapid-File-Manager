package app.filemanagerpro.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.filemanagerpro.R
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import java.io.File

/**
 * Shows a picture inside the app: from the vault, so the gallery never keeps thumbnails or copies of it,
 * and any file opened as a picture. Not kept in the image cache, so nothing of it stays in memory once the vault locks.
 */
@Composable
fun PictureViewer(file: File, secure: Boolean, onClose: () -> Unit) {
    val policy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, securePolicy = policy)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val context = LocalContext.current
        val request = remember(file) {
            ImageRequest.Builder(context).data(file).memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                request,
                file.name,
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            scale = if (scale > 1f) 1f else 2.5f
                            offset = Offset.Zero
                        })
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, change, _ ->
                            scale = (scale * change).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + pan * scale
                        }
                    }
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                contentScale = ContentScale.Fit,
            )
            Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(4.dp)) {
                CompositionLocalProvider(LocalContentColor provides Color.White) { SymbolButton(R.drawable.ic_close, "Close", onClose) }
            }
        }
    }
}
