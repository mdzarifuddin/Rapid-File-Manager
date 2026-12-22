package app.filemanagerpro

import android.app.usage.StorageStatsManager
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import app.filemanagerpro.engine.FileEntry
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The phone's own storage. "/storage/emulated/0" only for the main user, not in a work profile. */
val internalRoot: String = Environment.getExternalStorageDirectory().path

data class Drive(
    val path: String,
    val name: String,
    val isPrimary: Boolean,
    val total: Long,
    val free: Long,
) {
    val used: Long get() = (total - free).coerceAtLeast(0)
}

class Drives(private val context: Context) {
    fun list(): List<Drive> {
        val manager = context.getSystemService(StorageManager::class.java)
        return manager.storageVolumes.mapNotNull { volume ->
            val dir = volume.directory ?: return@mapNotNull null
            if (volume.state != Environment.MEDIA_MOUNTED) return@mapNotNull null
            val (total, free) = space(dir, volume.isPrimary) ?: return@mapNotNull null
            val name = if (volume.isPrimary) "Internal storage" else volume.getDescription(context)
            Drive(dir.path, name, volume.isPrimary, total, free)
        }
    }

    private fun space(dir: File, primary: Boolean): Pair<Long, Long>? = try {
        if (primary) {
            // Reports the size printed on the box, not just the user partition.
            val stats = context.getSystemService(StorageStatsManager::class.java)
            stats.getTotalBytes(StorageManager.UUID_DEFAULT) to stats.getFreeBytes(StorageManager.UUID_DEFAULT)
        } else {
            StatFs(dir.path).let { it.totalBytes to it.availableBytes }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null // Removed while we were asking.
    }
}

enum class Category(val label: String, val icon: Int, val where: String) {
    IMAGES("Images", R.drawable.ic_image, "${FileColumns.MEDIA_TYPE}=${FileColumns.MEDIA_TYPE_IMAGE}"),
    VIDEOS("Videos", R.drawable.ic_movie, "${FileColumns.MEDIA_TYPE}=${FileColumns.MEDIA_TYPE_VIDEO}"),
    AUDIO("Audio", R.drawable.ic_music_note, "${FileColumns.MEDIA_TYPE}=${FileColumns.MEDIA_TYPE_AUDIO}"),
    DOCUMENTS("Documents", R.drawable.ic_description, "${FileColumns.MEDIA_TYPE}=${FileColumns.MEDIA_TYPE_DOCUMENT}"),
    ARCHIVES(
        "Archives",
        R.drawable.ic_folder_zip,
        listOf("zip", "rar", "7z", "tar", "gz").joinToString(" OR ", "(", ")") { "${FileColumns.DISPLAY_NAME} LIKE '%.$it'" },
    ),
    APKS("APKs", R.drawable.ic_android, "${FileColumns.DISPLAY_NAME} LIKE '%.apk'");

    /** Shown under folder headings, as a gallery does. */
    val byFolder get() = this == IMAGES || this == VIDEOS || this == AUDIO
}

data class AppItem(
    val packageName: String,
    val label: String,
    val size: Long,
    val isSystem: Boolean,
    val version: String = "",
    /** The main APK first, then the parts of an app that Play delivered split by screen size or language. */
    val apks: List<String> = emptyList(),
)

/** Apps that have an icon in the launcher. */
fun installedApps(context: Context): List<AppItem> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .map { info ->
            val files = listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()
            val version = runCatching { pm.getPackageInfo(info.packageName, 0).versionName }.getOrNull().orEmpty()
            AppItem(info.packageName, info.loadLabel(pm).toString(), files.sumOf { File(it).length() }, info.flags and ApplicationInfo.FLAG_SYSTEM != 0, version, files)
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

/** Android's own media index: instant answers for categories and recent files, no scanning. */
class MediaIndex(private val context: Context) {
    private val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    /** The gallery's own address for a picture, which lets it swipe on to the next one. Null when it isn't indexed. */
    fun pictureUri(path: String): Uri? {
        val pictures = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return context.contentResolver.query(pictures, arrayOf(FileColumns._ID), "${FileColumns.DATA}=?", arrayOf(path), null)?.use { c ->
            if (c.moveToFirst()) ContentUris.withAppendedId(pictures, c.getLong(0)) else null
        }
    }

    /** Tells Android about files we created or moved; otherwise their size stays unknown to every app. */
    fun update(paths: List<String>) {
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    fun count(category: Category): Int =
        context.contentResolver.query(uri, arrayOf(FileColumns._ID), category.where, null, null)?.use { it.count } ?: 0

    /** Total size on the phone's own storage. */
    fun size(category: Category): Long {
        val primary = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        var total = 0L
        context.contentResolver.query(primary, arrayOf(FileColumns.SIZE), category.where, null, null)?.use { c ->
            while (c.moveToNext()) total += c.getLong(0)
        }
        return total
    }

    fun largest(limit: Int): List<FileEntry> =
        query("${FileColumns.MIME_TYPE} IS NOT NULL AND ${FileColumns.SIZE}>1000000", limit, FileColumns.SIZE)

    fun files(category: Category): List<FileEntry> = query(category.where, null)

    fun recent(limit: Int): List<FileEntry> = query("${FileColumns.MIME_TYPE} IS NOT NULL AND ${FileColumns.SIZE}>0", limit)

    private fun query(where: String, limit: Int?, by: String = FileColumns.DATE_MODIFIED): List<FileEntry> {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(by))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            if (limit != null) putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val columns = arrayOf(FileColumns.DATA, FileColumns.SIZE, FileColumns.DATE_MODIFIED)
        val out = ArrayList<FileEntry>()
        context.contentResolver.query(uri, columns, args, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                out.add(FileEntry(path, path.substringAfterLast('/'), false, c.getLong(1), c.getLong(2) * 1000))
            }
        }
        return out
    }
}

/**
 * A copy of an installed app that can be sent or kept, named like "WhatsApp 2.24.1.apk".
 * An app delivered in parts becomes one .apks file, which split installers such as SAI open.
 */
fun exportApk(app: AppItem, folder: File): File {
    folder.mkdirs()
    val name = "${app.label} ${app.version}".trim().replace(Regex("""[\\/:*?"<>|\x00-\x1F]"""), "_").take(120)
    val single = app.apks.size == 1
    val target = File(folder, "$name.${if (single) "apk" else "apks"}")
    val temp = File(folder, ".${target.name}.part")
    try {
        if (single) {
            File(app.apks[0]).copyTo(temp, overwrite = true)
        } else {
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                for (path in app.apks) {
                    zip.putNextEntry(ZipEntry(File(path).name))
                    File(path).inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) throw IOException("The copy couldn't be saved")
        return target
    } finally {
        temp.delete()
    }
}
