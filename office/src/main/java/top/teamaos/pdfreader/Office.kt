package top.teamaos.pdfreader

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.runBlocking
import top.teamaos.pdfreader.core.DocumentTabs
import top.teamaos.pdfreader.data.ReaderDatabase
import top.teamaos.pdfreader.data.ThumbnailStore
import top.teamaos.pdfreader.office.OfficeFormats
import top.teamaos.pdfreader.ui.OfficeActivity
import top.teamaos.pdfreader.ui.ReaderActivity
import java.io.File

/** The way into the readers. */
object Office {
    /** Files without an extension, such as README, are recognised by their content. */
    fun canOpen(name: String): Boolean =
        OfficeFormats.extensionOf(name).let { it.isEmpty() || it == "pdf" || it in OfficeFormats.EXTENSIONS }

    /** [asPdf] opens a file in the PDF reader whatever its name says. */
    fun open(context: Context, file: File, asPdf: Boolean = OfficeFormats.extensionOf(file.name) == "pdf") {
        val screen = if (asPdf) ReaderActivity::class.java else OfficeActivity::class.java
        context.startActivity(Intent(context, screen).setData(Uri.fromFile(file)))
    }

    /** Closes documents that lie in [folder]. Call on the main thread, after their screens are gone. */
    fun close(folder: File) {
        val prefix = folder.path + "/"
        DocumentTabs.tabs.filter { it.uri.path?.startsWith(prefix) == true }.forEach(DocumentTabs::close)
    }

    /** Wipes everything the readers noted about documents in [folder]: history, covers and exported copies. */
    fun forget(context: Context, folder: File) {
        runBlocking { ReaderDatabase.get(context).removeUnder(Uri.fromFile(folder).toString() + "/") }
        ThumbnailStore.get(context).clearMemory()
        for (name in listOf("thumbs", "shared", "extracted")) File(context.cacheDir, name).deleteRecursively()
    }

    /** Saving a PDF writes a full copy to the cache first; one left by a killed app is never needed again. */
    fun clearLeftovers(context: Context, olderThan: Long) {
        context.cacheDir.listFiles { f -> f.name.startsWith("save-") && f.lastModified() < olderThan }?.forEach { it.delete() }
    }
}
