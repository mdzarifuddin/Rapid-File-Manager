package app.filemanagerpro

import android.app.Application
import app.filemanagerpro.engine.FileOps
import app.filemanagerpro.engine.Junk
import app.filemanagerpro.engine.RecycleBin
import app.filemanagerpro.engine.TempJournal
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import java.io.File
import java.nio.file.Paths

class App : Application(), SingletonImageLoader.Factory {
    private val journal by lazy { TempJournal(File(filesDir, "unfinished-copies")) }
    val drives by lazy { Drives(this) }
    val media by lazy { MediaIndex(this) }
    val ops by lazy { FileOps(journal) }
    val bin by lazy { RecycleBin(ops) { drives.list().map { Paths.get(it.path) } } }
    val junk = Junk()
    val operations by lazy { Operations(this) { journal.cleanUp() } }

    override fun onCreate() {
        super.onCreate()
        operations.prepare()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache(null) // The originals are already on the phone; copies would only waste storage.
            .crossfade(false)
            .build()
}
