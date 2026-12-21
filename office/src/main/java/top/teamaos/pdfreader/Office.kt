package top.teamaos.pdfreader

import android.content.Context
import android.content.Intent
import android.net.Uri
import top.teamaos.pdfreader.office.OfficeFormats
import top.teamaos.pdfreader.ui.OfficeActivity
import top.teamaos.pdfreader.ui.ReaderActivity
import java.io.File

/** The way into the readers. */
object Office {
    /** Files without an extension, such as README, are recognised by their content. */
    fun canOpen(name: String): Boolean =
        OfficeFormats.extensionOf(name).let { it.isEmpty() || it == "pdf" || it in OfficeFormats.EXTENSIONS }

    fun open(context: Context, file: File) {
        val screen = if (OfficeFormats.extensionOf(file.name) == "pdf") ReaderActivity::class.java else OfficeActivity::class.java
        context.startActivity(Intent(context, screen).setData(Uri.fromFile(file)))
    }

    /** Saving a PDF writes a full copy to the cache first; one left by a killed app is never needed again. */
    fun clearLeftovers(context: Context, olderThan: Long) {
        context.cacheDir.listFiles { f -> f.name.startsWith("save-") && f.lastModified() < olderThan }?.forEach { it.delete() }
    }
}
