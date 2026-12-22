package app.filemanagerpro

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** A newer version published as a GitHub release, with its APK attached. */
class Update(val version: String, val notes: String, val apkUrl: String, val size: Long)

/**
 * New versions come from the GitHub releases of this project. This is the only thing the app uses the internet for.
 * Android never installs an app silently: the app downloads the APK, checks it, and Android asks the user to confirm.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "update")

    val currentVersion: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** Debug builds have another package name, so a release could never be installed over them. */
    val isAvailable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    /** At most once every few hours, and not again the day the user said "Later". */
    fun isCheckDue(): Boolean {
        val now = System.currentTimeMillis()
        return isAvailable && now - prefs.getLong(LAST_CHECK, 0) > CHECK_EVERY && now > prefs.getLong(SNOOZED_UNTIL, 0)
    }

    fun snooze() = prefs.edit().putLong(SNOOZED_UNTIL, System.currentTimeMillis() + SNOOZE).apply()

    /** Blocking. Null when this is already the newest version. Throws IOException when GitHub can't be reached. */
    fun check(): Update? {
        val json = JSONObject(get(LATEST_RELEASE).use { it.inputStream.bufferedReader().readText() })
        prefs.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
        val version = json.getString("tag_name").removePrefix("v")
        if (json.optBoolean("draft") || json.optBoolean("prerelease") || !isNewer(version, currentVersion)) return null
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") }
            ?: return null
        return Update(version, json.optString("body").trim(), apk.getString("browser_download_url"), apk.optLong("size"))
    }

    /** Blocking and cancellable. Returns the checked APK, or throws with a message that can be shown to the user. */
    suspend fun download(update: Update, onProgress: (Float) -> Unit): File {
        folder.deleteRecursively()
        folder.mkdirs()
        val file = File(folder, "FileManagerPro-${update.version}.apk")
        try {
            get(update.apkUrl).use { connection ->
                val total = connection.contentLengthLong.takeIf { it > 0 } ?: update.size
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
            }
            verify(file)
            return file
        } catch (e: Throwable) {
            folder.deleteRecursively()
            throw e
        }
    }

    /** Opens Android's installer. The first time, Android asks to allow installs from this app. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Leftover downloads, once the update is installed or was given up. */
    fun cleanUp() {
        folder.deleteRecursively()
    }

    /** Android would refuse a different signer anyway, but only after the user tapped Install. Better to say so first. */
    private fun verify(apk: File) {
        val pm = context.packageManager
        val archive = archiveInfo(pm, apk) ?: throw IOException("The download is damaged. Try again later")
        val installed = installedInfo(pm)
        if (archive.packageName != context.packageName) throw IOException("The download is not this app")
        if (archive.longVersionCode <= installed.longVersionCode) throw IOException("The download is not newer than this version")
        val theirs = archive.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val ours = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (theirs.isEmpty() || theirs != ours) throw IOException("The download is not signed by the maker of this app")
    }

    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
        }

    private fun installedInfo(pm: PackageManager): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }

    private fun get(url: String): Connection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        // GitHub refuses requests without one.
        connection.setRequestProperty("User-Agent", "FileManagerPro/$currentVersion")
        if (connection.responseCode !in 200..299) {
            connection.disconnect()
            throw IOException(if (connection.responseCode == 404) "No release has been published yet" else "GitHub answered ${connection.responseCode}")
        }
        return Connection(connection)
    }

    private class Connection(private val c: HttpURLConnection) : AutoCloseable {
        val inputStream get() = c.inputStream
        val contentLengthLong get() = c.contentLengthLong
        override fun close() = c.disconnect()
    }

    companion object {
        private const val LATEST_RELEASE = "https://api.github.com/repos/mdzarifuddin/Rapid-File-Explorar/releases/latest"
        private const val LAST_CHECK = "lastCheck"
        private const val SNOOZED_UNTIL = "snoozedUntil"
        private const val CHECK_EVERY = 6L * 60 * 60 * 1000
        private const val SNOOZE = 24L * 60 * 60 * 1000

        /** "0.10.0" is newer than "0.9.2". Anything after a dash, such as "-beta", is ignored. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
