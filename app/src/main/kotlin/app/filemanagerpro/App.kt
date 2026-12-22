package app.filemanagerpro

import android.app.Application
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.filemanagerpro.engine.BatchRename
import app.filemanagerpro.engine.Duplicates
import app.filemanagerpro.engine.FileOps
import app.filemanagerpro.engine.Junk
import app.filemanagerpro.engine.RecycleBin
import app.filemanagerpro.engine.TempJournal
import app.filemanagerpro.engine.TextFile
import app.filemanagerpro.engine.Vault
import app.filemanagerpro.engine.Zip
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import java.io.File
import java.nio.file.Paths
import kotlin.concurrent.thread
import top.teamaos.pdfreader.Office

class App : Application(), SingletonImageLoader.Factory {
    private val journal by lazy { TempJournal(File(filesDir, "unfinished-copies")) }
    /** Files opened from inside a ZIP live here for a day. */
    val previews by lazy { File(cacheDir, "previews") }
    val drives by lazy { Drives(this) }
    val media by lazy { MediaIndex(this) }
    val ops by lazy { FileOps(journal) }
    val bin by lazy { RecycleBin(ops) { drives.list().map { Paths.get(it.path) } } }
    val zip by lazy { Zip(journal, others = OtherArchives) }
    val text by lazy { TextFile(journal) }
    val batchRename by lazy { BatchRename(ops) }
    val duplicates by lazy { Duplicates(bin) }
    val vault by lazy { Vault(Environment.getExternalStorageDirectory().toPath().resolve(Vault.FOLDER), PhoneKey(), journal) }
    var vaultOpen by mutableStateOf(false)

    /** Decrypted files that are being looked at. Emptied when the vault locks and when the app starts. */
    val vaultPreviews by lazy { File(cacheDir, "vault") }
    val guard by lazy { Guard(this) }
    val updater by lazy { Updater(this) }
    val junk = Junk()
    val operations by lazy { Operations(this) {
            journal.cleanUp()
            // Left behind when the app was closed with the vault open.
            if (vaultPreviews.exists()) wipePreviews()
            val yesterday = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            previews.listFiles { f -> f.lastModified() < yesterday }?.forEach { it.deleteRecursively() }
            Office.clearLeftovers(this, yesterday)
            // A downloaded update is either installed by now or was given up.
            updater.cleanUp()
            // Copies of apps made for sharing; the app they were sent to has read them by now.
            File(cacheDir, "apps").deleteRecursively()
        } }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(guard)
        operations.prepare()
    }

    fun lockVault() {
        if (!vaultOpen) return
        vault.lock()
        vaultOpen = false
        guard.closeVaultScreens {
            Office.close(vaultPreviews)
            thread(name = "vault-clean-up") { if (vaultPreviews.exists()) wipePreviews() }
        }
    }

    private fun wipePreviews() {
        Office.forget(this, vaultPreviews)
        vaultPreviews.deleteRecursively()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache(null) // The originals are already on the phone; copies would only waste storage.
            .crossfade(false)
            .build()
}
