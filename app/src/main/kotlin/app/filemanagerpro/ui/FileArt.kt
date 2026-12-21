package app.filemanagerpro.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.filemanagerpro.R
import app.filemanagerpro.engine.FileEntry
import coil3.compose.AsyncImage
import java.io.File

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

private val Looks: Map<String, Look> = buildMap {
    fun put(look: Look, vararg extensions: String) = extensions.forEach { put(it, look) }
    put(Look(Hue.Image, R.drawable.ic_image), "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "svg")
    put(Look(Hue.Video, R.drawable.ic_movie), "mp4", "mkv", "webm", "3gp", "mov", "avi")
    put(Look(Hue.Audio, R.drawable.ic_music_note), "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr")
    put(Look(Hue.Apk, R.drawable.ic_android), "apk", "apks", "xapk")
    put(Look(Hue.Archive, R.drawable.ic_folder_zip), "zip", "rar", "7z", "tar", "gz")
    put(Look(Hue.Pdf, null), "pdf")
    put(Look(Hue.Document, null), "doc", "docx", "odt", "rtf", "txt", "md")
    put(Look(Hue.Sheet, null), "xls", "xlsx", "csv", "ods")
    put(Look(Hue.Slides, null), "ppt", "pptx", "odp")
}

private val Thumbnails = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "mp4", "mkv", "webm", "3gp", "mov")

/** Android's standard folders carry a small emblem. */
private val Emblems = mapOf(
    "DCIM" to R.drawable.ic_photo_camera,
    "Camera" to R.drawable.ic_photo_camera,
    "Pictures" to R.drawable.ic_image,
    "Movies" to R.drawable.ic_movie,
    "Music" to R.drawable.ic_music_note,
    "Download" to R.drawable.ic_download,
    "Documents" to R.drawable.ic_description,
    "Android" to R.drawable.ic_android,
)

private val EmblemColor = Color(0xFF12688F)

/** Folder, picture thumbnail, or a coloured page for everything else. */
@Composable
fun FileMark(entry: FileEntry, size: Dp = 44.dp) {
    Box(Modifier.size(size), Alignment.Center) {
        val ext = entry.extension
        when {
            entry.isDirectory -> {
                Image(painterResource(R.drawable.art_folder), null, Modifier.fillMaxSize(), alpha = if (entry.isHidden) 0.55f else 1f)
                Emblems[entry.name]?.let {
                    Box(
                        Modifier.align(Alignment.BottomStart).offset(x = size * 0.04f, y = -size * 0.08f)
                            .size(size * 0.42f).background(EmblemColor, RoundedCornerShape(3.dp)),
                        Alignment.Center,
                    ) { Icon(painterResource(it), null, Modifier.size(size * 0.32f), Color.White) }
                }
            }
            ext in Thumbnails -> {
                val look = Looks.getValue(ext)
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

@Composable
private fun Page(ext: String, size: Dp) {
    val look = Looks[ext]
    Image(painterResource(R.drawable.art_page), null, Modifier.size(size), colorFilter = ColorFilter.tint(look?.color ?: Hue.Other))
    Image(painterResource(R.drawable.art_page_fold), null, Modifier.size(size))
    val low = Modifier.offset(y = size * 0.12f)
    if (look?.icon != null) {
        Icon(painterResource(look.icon), null, low.size(size * 0.46f), Color.White)
    } else if (ext.length in 1..4) {
        val letters = (size.value * if (ext.length == 4) 0.21f else 0.26f).sp
        Text(ext.uppercase(), low, Color.White, maxLines = 1, style = TextStyle(fontSize = letters, fontWeight = FontWeight.Bold))
    }
}

/** Round coloured button face used on Home and in the side menu. */
@Composable
fun RoundMark(icon: Int, color: Color, size: Dp = 48.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color), Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.52f), Color.White)
    }
}
