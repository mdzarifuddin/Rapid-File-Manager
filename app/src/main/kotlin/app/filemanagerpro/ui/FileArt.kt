package app.filemanagerpro.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.filemanagerpro.R
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.FolderInfo
import app.filemanagerpro.engine.Kind
import app.filemanagerpro.engine.Listing
import coil3.compose.AsyncImage
import java.io.File
import java.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One colour per kind of file, used for file icons and the Home shortcuts alike. */
object Hue {
    val Image = Color(0xFF2E8B57)
    val Video = Color(0xFF7B4FC9)
    val Audio = Color(0xFFD9541E)
    val Document = Color(0xFF2B6CD4)
    val Sheet = Color(0xFF1E8449)
    val Slides = Color(0xFFC94A1A)
    val Pdf = Color(0xFFCC2F35)
    val Archive = Color(0xFF8D6239)
    val Apk = Color(0xFF4C8A1F)
    val Download = Color(0xFF00838F)
    val Other = Color(0xFF66727E)
}

private class Look(val color: Color, val icon: Int?)

/** Kinds without a symbol show their extension as letters instead. */
private val Looks = mapOf(
    Kind.IMAGE to Look(Hue.Image, R.drawable.ic_image),
    Kind.VIDEO to Look(Hue.Video, R.drawable.ic_movie),
    Kind.AUDIO to Look(Hue.Audio, R.drawable.ic_music_note),
    Kind.APK to Look(Hue.Apk, R.drawable.ic_android),
    Kind.ARCHIVE to Look(Hue.Archive, R.drawable.ic_folder_zip),
    Kind.PDF to Look(Hue.Pdf, null),
    Kind.DOCUMENT to Look(Hue.Document, null),
    Kind.SHEET to Look(Hue.Sheet, null),
    Kind.SLIDES to Look(Hue.Slides, null),
)

private val Thumbnails = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "mp4", "mkv", "webm", "3gp", "mov")

/** Folders whose purpose is clear from the name. */
private val NameEmblems = mapOf(
    "dcim" to R.drawable.ic_photo_camera_fill,
    "camera" to R.drawable.ic_photo_camera_fill,
    "screenshots" to R.drawable.ic_screenshot,
    "pictures" to R.drawable.ic_image_fill,
    "movies" to R.drawable.ic_movie_fill,
    "music" to R.drawable.ic_music_note,
    "recordings" to R.drawable.ic_mic_fill,
    "download" to R.drawable.ic_download,
    "documents" to R.drawable.ic_description_fill,
    "android" to R.drawable.ic_android,
    "alarms" to R.drawable.ic_notifications_fill,
    "notifications" to R.drawable.ic_notifications_fill,
    "ringtones" to R.drawable.ic_notifications_fill,
    "whatsapp" to R.drawable.ic_chat_fill,
    "telegram" to R.drawable.ic_chat_fill,
    "messenger" to R.drawable.ic_chat_fill,
)

/** What a folder mostly holds. */
private val KindEmblems = mapOf(
    Kind.IMAGE to R.drawable.ic_image_fill,
    Kind.VIDEO to R.drawable.ic_movie_fill,
    Kind.AUDIO to R.drawable.ic_music_note,
    Kind.PDF to R.drawable.ic_picture_as_pdf_fill,
    Kind.DOCUMENT to R.drawable.ic_description_fill,
    Kind.SHEET to R.drawable.ic_table_chart_fill,
    Kind.SLIDES to R.drawable.ic_slideshow_fill,
    Kind.ARCHIVE to R.drawable.ic_folder_zip_fill,
    Kind.APK to R.drawable.ic_android,
    Kind.MEDIA to R.drawable.ic_perm_media_fill,
    Kind.MIXED to R.drawable.ic_category_fill,
)

private val FoldTint = Color.White.copy(alpha = 0.45f)

/** Set from the "Show hidden files" option, so that counts match what the folder will show. */
val LocalShowHidden = compositionLocalOf { false }

private class Known(val modified: Long, val showHidden: Boolean, val info: FolderInfo)

private val known = LruCache<String, Known>(1000)

/** Few at a time, so that looking into folders never competes with opening one. */
private val peeking = Dispatchers.IO.limitedParallelism(2)

/** What is inside a folder, read in the background and only for folders on screen. Null until known. */
@Composable
fun folderInfo(entry: FileEntry): FolderInfo? {
    // Folders inside a ZIP have no real path.
    if (!entry.isDirectory || !entry.path.startsWith("/")) return null
    val showHidden = LocalShowHidden.current
    val info by produceState(known[entry.path]?.takeIf { it.showHidden == showHidden }?.info, entry, showHidden) {
        delay(PEEK_DELAY_MS) // Folders that only fly past while scrolling are never read.
        withContext(peeking) {
            val dir = Paths.get(entry.path)
            val modified = Listing.entry(dir)?.modified ?: return@withContext null
            val old = known[entry.path]
            if (old != null && old.modified == modified && old.showHidden == showHidden) return@withContext old.info
            FolderInfo.read(dir, showHidden)?.also { known.put(entry.path, Known(modified, showHidden, it)) }
        }?.let { value = it }
    }
    return info
}

private const val PEEK_DELAY_MS = 120L

/** Folder, picture thumbnail, or a coloured page for everything else. */
@Composable
fun FileMark(entry: FileEntry, size: Dp = 44.dp) {
    Box(Modifier.size(size), Alignment.Center) {
        val ext = entry.extension
        when {
            entry.isDirectory -> {
                val info = folderInfo(entry)
                val emblem = NameEmblems[entry.name.lowercase()] ?: KindEmblems[info?.kind]
                val picture = folderPicture(LocalContext.current, emblem, info?.count != 0, with(LocalDensity.current) { size.roundToPx() })
                Image(picture, null, Modifier.fillMaxSize(), alpha = if (entry.isHidden) 0.55f else 1f)
            }
            ext in Thumbnails -> {
                val look = Looks.getValue(Kind.of(ext)!!)
                Box(Modifier.size(size * 0.92f).clip(RoundedCornerShape(5.dp)).background(look.color), Alignment.Center) {
                    // Stays visible if the picture can't be read.
                    Icon(painterResource(look.icon!!), null, Modifier.size(size * 0.5f), Color.White)
                    AsyncImage(remember(entry.path) { File(entry.path) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            else -> Page(ext, size)
        }
    }
}

/** Every folder of one look shares a picture, which keeps long folder lists smooth. */
private val folderPictures = LruCache<Triple<Int?, Boolean, Int>, ImageBitmap>(60)

/** Two-tone folder on a 48-unit grid. Paper shows at the top unless the folder is empty. */
private fun folderPicture(context: Context, emblem: Int?, hasFiles: Boolean, pixels: Int): ImageBitmap {
    val key = Triple(emblem, hasFiles, pixels)
    folderPictures[key]?.let { return it }
    val picture = ImageBitmap(pixels, pixels)
    val u = pixels / 48f
    fun round(units: Float) = CornerRadius(units * u)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(picture), Size(pixels.toFloat(), pixels.toFloat())) {
        val back = Color(0xFF2C78CC)
        drawRoundRect(back, Offset(3 * u, 6 * u), Size(19 * u, 18 * u), round(3.5f))
        drawRoundRect(back, Offset(3 * u, 10 * u), Size(42 * u, 28 * u), round(3.5f))
        if (hasFiles) drawRoundRect(Color(0xFFF7FAFD), Offset(7 * u, 12.5f * u), Size(34 * u, 12 * u), round(1.5f))
        val front = Brush.verticalGradient(listOf(Color(0xFF6DB9F7), Color(0xFF3A8CE4)), 16 * u, 43 * u)
        drawRoundRect(front, Offset(3 * u, 16 * u), Size(42 * u, 27 * u), round(3.5f))
        emblem?.let { context.getDrawable(it)?.mutate() }?.let {
            it.setTint(android.graphics.Color.WHITE)
            it.setBounds((14.5f * u).toInt(), (20 * u).toInt(), (33.5f * u).toInt(), (39 * u).toInt())
            drawIntoCanvas { canvas -> it.draw(canvas.nativeCanvas) }
        }
    }
    folderPictures.put(key, picture)
    return picture
}

/** Coloured page with a folded corner, on the same grid. */
private fun Modifier.pageArt(color: Color) = drawWithCache {
    val u = size.width / 48f
    val page = Path().apply {
        moveTo(11 * u, 3 * u)
        lineTo(29 * u, 3 * u)
        lineTo(40 * u, 14 * u)
        lineTo(40 * u, 42 * u)
        quadraticTo(40 * u, 45 * u, 37 * u, 45 * u)
        lineTo(11 * u, 45 * u)
        quadraticTo(8 * u, 45 * u, 8 * u, 42 * u)
        lineTo(8 * u, 6 * u)
        quadraticTo(8 * u, 3 * u, 11 * u, 3 * u)
        close()
    }
    val fold = Path().apply {
        moveTo(29 * u, 3 * u)
        lineTo(40 * u, 14 * u)
        lineTo(29 * u, 14 * u)
        close()
    }
    onDrawBehind {
        drawPath(page, color)
        drawPath(fold, FoldTint)
    }
}

@Composable
private fun Page(ext: String, size: Dp) {
    val look = Looks[Kind.of(ext)]
    Box(Modifier.size(size).pageArt(look?.color ?: Hue.Other))
    val low = Modifier.offset(y = size * 0.12f)
    if (look?.icon != null) {
        Icon(painterResource(look.icon), null, low.size(size * 0.46f), Color.White)
    } else if (ext.length in 1..4) {
        val letters = (size.value * if (ext.length == 4) 0.21f else 0.26f).sp
        Text(ext.uppercase(), low, Color.White, maxLines = 1, style = TextStyle(fontSize = letters, fontWeight = FontWeight.Bold))
    }
}

@Composable
fun AppLogo(size: Dp = 60.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.24f)), Alignment.Center) {
        // The launcher artwork has a wide margin for the system to crop; show only its middle.
        Image(painterResource(R.drawable.launcher_back), null, Modifier.requiredSize(size * 1.5f))
        Image(painterResource(R.drawable.launcher_mark), null, Modifier.requiredSize(size * 1.5f))
    }
}
