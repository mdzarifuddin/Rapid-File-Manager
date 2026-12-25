package app.filemanagerpro

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import app.filemanagerpro.engine.Failure
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.Job
import app.filemanagerpro.engine.OpResult
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import rikka.shizuku.Shizuku

/**
 * Android/data and Android/obb belong to each app alone since Android 11. Shizuku runs a small service
 * as the shell user, which may still read and write there, and this talks to it.
 */
object AppsFolders {
    enum class State { MISSING, NEEDS_PERMISSION, READY }

    private const val REQUEST = 4711
    private val pattern = Regex("/Android/(data|obb)(/|$)")

    @Volatile private var service: IFileService? = null

    fun isAppsOwn(path: String) = pattern.containsMatchIn(path)

    fun state(): State = when {
        !runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() }.getOrDefault(false) -> State.MISSING
        Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.NEEDS_PERMISSION
        else -> State.READY
    }

    /** Asks Shizuku for access; [onResult] runs on the main thread. */
    fun ask(onResult: (Boolean) -> Unit) {
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQUEST) return
                Shizuku.removeRequestPermissionResultListener(this)
                onResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        Shizuku.requestPermission(REQUEST)
    }

    /** Blocks until the service is up, so call it off the main thread. */
    private fun connected(context: Context): IFileService {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        if (state() != State.READY) throw IOException("Shizuku isn't running")
        val ready = CountDownLatch(1)
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, FileService::class.java.name))
            .daemon(false)
            .processNameSuffix("files")
            .version(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null && binder.pingBinder()) service = IFileService.Stub.asInterface(binder)
                ready.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching { Shizuku.bindUserService(args, connection) }.onFailure { ready.countDown() }
        }
        ready.await(10, TimeUnit.SECONDS)
        return service ?: throw IOException("Shizuku didn't answer. Open Shizuku and check that it is running")
    }

    fun list(context: Context, path: String, showHidden: Boolean): List<FileEntry> {
        val lines = connected(context).list(path) ?: throw IOException("This folder can't be read")
        return lines.mapNotNull { line ->
            val p = line.split('\u0000')
            if (p.size < 4) return@mapNotNull null
            FileEntry("${path.trimEnd('/')}/${p[0]}", p[0], p[1] == "1", p[2].toLongOrNull() ?: 0, p[3].toLongOrNull() ?: 0)
        }.filter { showHidden || !it.isHidden }
    }

    /** A copy of the file in this app's cache, which other screens and apps can open. */
    fun fetch(context: Context, path: String, into: File): File {
        into.mkdirs()
        val target = File(into, path.substringAfterLast('/'))
        val pfd = connected(context).open(path) ?: throw IOException("The file can't be read")
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }

    fun copy(context: Context, sources: List<String>, folder: String, move: Boolean, job: Job): OpResult {
        val files = connected(context)
        val failures = mutableListOf<Failure>()
        val outputs = mutableListOf<String>()
        for (source in sources) {
            if (job.isCancelled) return OpResult(outputs.size, 0, failures, true, outputs)
            val name = source.substringAfterLast('/')
            var target = "${folder.trimEnd('/')}/$name"
            var n = 2
            while (files.list(folder)?.any { it.substringBefore('\u0000') == target.substringAfterLast('/') } == true) {
                target = "${folder.trimEnd('/')}/${name.substringBeforeLast('.', name)} ($n)${name.substring(name.substringBeforeLast('.', name).length)}"
                n++
            }
            val error = files.copy(source, target) ?: if (move) files.delete(source) else null
            if (error == null) outputs += target else failures += Failure(source, error)
        }
        return OpResult(outputs.size, 0, failures, false, outputs)
    }

    fun delete(context: Context, paths: List<String>, job: Job): OpResult {
        val files = connected(context)
        val failures = mutableListOf<Failure>()
        var done = 0
        for (path in paths) {
            if (job.isCancelled) return OpResult(done, 0, failures, true)
            val error = files.delete(path)
            if (error == null) done++ else failures += Failure(path, error)
        }
        return OpResult(done, 0, failures, false)
    }
}

/** Runs inside Shizuku's shell process, not in the app: keep it to plain java.io. */
class FileService : IFileService.Stub() {
    override fun destroy() = exitProcess(0)

    /**
     * This service runs as the shell user, which can read ANY path — including other
     * apps' private /data/data and system files. The app only ever needs shared
     * storage, so every request is confined to /storage/ (resolved through
     * canonicalPath so "/storage/../data/..." traversal can't escape). A path outside
     * it is rejected here, in the privileged process, not merely in the UI.
     */
    private fun safe(path: String?): File? {
        val raw = path ?: return null
        val canonical = runCatching { File(raw).canonicalFile }.getOrNull() ?: return null
        return if (canonical.path == "/storage" || canonical.path.startsWith("/storage/")) canonical else null
    }

    override fun list(path: String?): MutableList<String>? =
        safe(path)?.listFiles()?.mapTo(ArrayList()) {
            "${it.name}\u0000${if (it.isDirectory) 1 else 0}\u0000${if (it.isDirectory) 0 else it.length()}\u0000${it.lastModified()}"
        }

    override fun open(path: String?): ParcelFileDescriptor? =
        runCatching { ParcelFileDescriptor.open(safe(path) ?: return null, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()

    override fun copy(from: String?, to: String?): String? = try {
        val source = safe(from) ?: return "Not allowed"
        val target = safe(to) ?: return "Not allowed"
        if (!source.exists()) "It is no longer there"
        else if (source.isDirectory) { source.copyRecursively(target, overwrite = false); null }
        else { target.parentFile?.mkdirs(); source.copyTo(target, overwrite = false); null }
    } catch (e: Exception) {
        e.message ?: "Couldn't copy"
    }

    override fun delete(path: String?): String? =
        if ((safe(path) ?: return "Not allowed").deleteRecursively()) null else "Couldn't delete"
}
