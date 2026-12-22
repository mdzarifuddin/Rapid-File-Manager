package app.filemanagerpro.ui

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.LruCache
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import app.filemanagerpro.AppItem
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.exportApk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Installed apps. Tap or hold one for what can be done with it. */
@Composable
fun AppsScreen(vm: MainViewModel, padding: PaddingValues) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val apps = vm.apps
    var picked by remember { mutableStateOf<AppItem?>(null) }
    // Android removes the app after its own prompt has closed, so wait for the news instead of guessing.
    DisposableEffect(Unit) {
        val removed = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = vm.refresh()
        }
        val filter = IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(context, removed, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(removed) }
    }
    if (apps == null) {
        Box(Modifier.padding(padding)) { SlowLoading() }
        return
    }
    Files(vm.gridView, padding = padding) {
        items(apps, key = { it.packageName }) { app ->
            val modifier = Modifier.fillMaxWidth().combinedClickable(
                onLongClickLabel = "Options",
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    picked = app
                },
            ) { picked = app }
            if (vm.gridView) Column(modifier.padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AppIcon(app.packageName, 52.dp)
                Text(
                    app.label,
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(context.bytes(app.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Row(
                modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AppIcon(app.packageName)
                Column {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(app.version.ifEmpty { null }, context.bytes(app.size), if (app.isSystem) "System app" else null).joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    picked?.let { app -> AppSheet(app, vm) { picked = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppSheet(app: AppItem, vm: MainViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    val target = Uri.parse("package:${app.packageName}")
    fun go(intent: Intent?) {
        onClose()
        if (intent == null) return vm.say("Can't open this app")
        runCatching { context.startActivity(intent) }.onFailure { vm.say("Can't open this app") }
    }
    /** Copies the APK first: the installed one can't be handed out directly, and it would carry a meaningless name. */
    fun export(action: String, into: File, then: (File) -> Unit) {
        if (busy != null) return
        busy = action
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { exportApk(app, into) }
                onClose()
                then(file)
            } catch (e: IOException) {
                vm.say("The app couldn't be copied. ${e.message ?: ""}".trim())
            } catch (_: SecurityException) {
                vm.say("Android doesn't allow copying this app")
            } finally {
                busy = null
            }
        }
    }
    ModalBottomSheet(onClose) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName, 52.dp)
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(app.label, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(app.version.ifEmpty { null }?.let { "Version $it" }, context.bytes(app.size)).joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SheetRow("Open", R.drawable.ic_open_in_new) { go(context.packageManager.getLaunchIntentForPackage(app.packageName)) }
            SheetRow(if (busy == SHARE) "Preparing…" else "Share APK", R.drawable.ic_share, busy == SHARE) {
                export(SHARE, File(context.cacheDir, "apps")) { file ->
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/vnd.android.package-archive")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, file.name)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(file.name, uri)
                    context.startActivity(Intent.createChooser(send, file.name))
                    if (app.apks.size > 1) vm.say("This app comes in ${app.apks.size} parts, so it is shared as one .apks file")
                }
            }
            SheetRow(if (busy == SAVE) "Saving…" else "Save APK", R.drawable.ic_download, busy == SAVE) {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "APKs")
                export(SAVE, folder) { file ->
                    MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
                    vm.say("Saved to Download/APKs/${file.name}")
                }
            }
            SheetRow("App info", R.drawable.ic_info) { go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, target)) }
            if (!app.isSystem) {
                SheetRow("Uninstall", R.drawable.ic_delete, tint = MaterialTheme.colorScheme.error) {
                    go(Intent(Intent.ACTION_DELETE, target))
                }
            }
        }
    }
}

@Composable
private fun SheetRow(label: String, @DrawableRes icon: Int, working: Boolean = false, tint: Color = Color.Unspecified, onClick: () -> Unit) {
    val color = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint
    Row(
        Modifier.fillMaxWidth().height(52.dp).clickable(enabled = !working, onClick = onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(painterResource(icon), null, Modifier.size(22.dp), if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else tint)
        }
        Text(label, Modifier.padding(start = 20.dp), style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** Icons already drawn, so scrolling back doesn't load them again. */
private val icons = LruCache<String, ImageBitmap>(200)

@Composable
private fun AppIcon(packageName: String, size: Dp = 42.dp) {
    val context = LocalContext.current
    val icon by produceState(icons.get(packageName), packageName) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toBitmap(144, 144).asImageBitmap().also { icons.put(packageName, it) }
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
    Box(Modifier.size(size)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

private const val SHARE = "share"
private const val SAVE = "save"
