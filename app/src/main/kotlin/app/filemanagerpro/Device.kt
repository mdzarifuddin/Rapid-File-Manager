package app.filemanagerpro

import android.app.usage.StorageStatsManager
import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import app.filemanagerpro.engine.FileEntry
import java.io.File
import java.io.IOException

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
    APKS("APKs", R.drawable.ic_android, "${FileColumns.DISPLAY_NAME} LIKE '%.apk'"),
}

/** Android's own media index: instant answers for categories and recent files, no scanning. */
class MediaIndex(private val context: Context) {
    private val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    fun count(category: Category): Int =
        context.contentResolver.query(uri, arrayOf(FileColumns._ID), category.where, null, null)?.use { it.count } ?: 0

    fun files(category: Category): List<FileEntry> = query(category.where, null)

    fun recent(limit: Int): List<FileEntry> = query("${FileColumns.MIME_TYPE} IS NOT NULL AND ${FileColumns.SIZE}>0", limit)

    private fun query(where: String, limit: Int?): List<FileEntry> {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(FileColumns.DATE_MODIFIED))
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
