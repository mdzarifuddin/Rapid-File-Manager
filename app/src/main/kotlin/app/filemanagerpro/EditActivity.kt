package app.filemanagerpro

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.filemanagerpro.engine.ChangedMeanwhileException
import app.filemanagerpro.engine.FileOps
import app.filemanagerpro.engine.LoadedText
import app.filemanagerpro.ui.AppTheme
import app.filemanagerpro.ui.Frame
import app.filemanagerpro.ui.Notice
import app.filemanagerpro.ui.SlowLoading
import app.filemanagerpro.ui.SymbolButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Paths
import java.security.MessageDigest

class EditViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    var loaded by mutableStateOf<LoadedText?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var clash by mutableStateOf(false)
    var isChanged by mutableStateOf(false)
    private var saving = false
    val messages = Channel<String>(Channel.BUFFERED)
    private val waiting = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** One of each message at a time, however often the same thing is tapped. */
    fun say(text: String) {
        if (waiting.add(text)) messages.trySend(text)
    }

    fun shown(text: String) {
        waiting.remove(text)
    }

    /** What the text box starts with: the file, or unsaved changes from last time. */
    var start = ""
        private set

    fun load(path: String) {
        if (loaded != null || problem != null) return
        viewModelScope.launch {
            try {
                val (text, draft) = withContext(Dispatchers.IO) { app.text.load(Paths.get(path)) to draft(path).takeIf { it.exists() }?.readText() }
                start = text.text
                if (draft != null && draft != text.text) {
                    start = draft
                    isChanged = true
                    say("Draft restored")
                }
                loaded = text
            } catch (e: IOException) {
                problem = FileOps.describe(e)
            }
        }
    }

    fun save(text: String, asCopy: Boolean, then: () -> Unit = {}) {
        val from = loaded ?: return
        if (saving) return
        saving = true
        viewModelScope.launch {
            try {
                val now = withContext(Dispatchers.IO) {
                    app.text.save(from, text, asCopy).also {
                        draft(from.source.path).delete()
                        app.media.update(listOf(it.source.path))
                    }
                }
                loaded = now
                isChanged = false
                say(if (asCopy) "Saved as ${now.source.name}" else "Saved")
                then()
            } catch (_: ChangedMeanwhileException) {
                clash = true
            } catch (e: IOException) {
                say("Not saved. ${FileOps.describe(e)}")
            } finally {
                saving = false
            }
        }
    }

    /** Android may close the app at any time once it is in the background. */
    fun keepDraft(text: String) {
        val path = loaded?.source?.path ?: return
        if (isChanged) runCatching { draft(path).apply { parentFile?.mkdirs() }.writeText(text) }
    }

    fun drop() {
        isChanged = false
        loaded?.source?.path?.let { draft(it).delete() }
    }

    private fun draft(path: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(app.filesDir, "drafts/$name")
    }
}

/** A plain text editor for notes, lists and settings files. */
class EditActivity : ComponentActivity() {
    private val vm: EditViewModel by viewModels()
    private var box: EditText? = null
    private val text get() = box?.text?.toString().orEmpty()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        val path = intent.getStringExtra(PATH) ?: return finish()
        vm.load(path)
        setContent {
            AppTheme {
                val snackbar = remember { SnackbarHostState() }
                var leaving by remember { mutableStateOf(false) }
                val leave = { if (vm.isChanged) leaving = true else finish() }
                BackHandler { leave() }
                LaunchedEffect(Unit) { for (m in vm.messages) try { snackbar.showSnackbar(m) } finally { vm.shown(m) } }
                Scaffold(
                    Modifier.imePadding(),
                    topBar = {
                        TopAppBar(
                            title = {
                                val name = (vm.loaded?.source?.path ?: path).substringAfterLast('/')
                                Text(if (vm.isChanged) "$name *" else name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            },
                            navigationIcon = { SymbolButton(R.drawable.ic_arrow_back, "Back", leave) },
                            actions = {
                                if (vm.isChanged) TextButton({ vm.save(text, false) }) { Text("Save", color = Frame.text, style = MaterialTheme.typography.titleMedium) }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(Frame.bar, Frame.bar, Frame.text, Frame.text, Frame.text),
                        )
                    },
                    snackbarHost = { SnackbarHost(snackbar) },
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        val problem = vm.problem
                        when {
                            problem != null -> Notice("This file can't be edited", problem)
                            vm.loaded == null -> SlowLoading()
                            else -> {
                                val ink = MaterialTheme.colorScheme.onBackground.toArgb()
                                // The theme can change while the screen stays open.
                                AndroidView({ editor(it, ink) }, Modifier.fillMaxSize(), update = { it.setTextColor(ink) })
                            }
                        }
                    }
                }
                if (leaving) {
                    AlertDialog(
                        onDismissRequest = { leaving = false },
                        title = { Text("Save changes?", style = MaterialTheme.typography.titleLarge) },
                        confirmButton = { TextButton({ leaving = false; vm.save(text, false, ::finish) }) { Text("Save") } },
                        dismissButton = {
                            TextButton({ vm.drop(); finish() }) { Text("Don't save", color = MaterialTheme.colorScheme.error) }
                        },
                    )
                }
                if (vm.clash) {
                    AlertDialog(
                        onDismissRequest = { vm.clash = false },
                        title = { Text("Another app changed this file", style = MaterialTheme.typography.titleLarge) },
                        text = { Text("Your text can be saved next to it as a new file. Nothing is overwritten.") },
                        confirmButton = { TextButton({ vm.clash = false; vm.save(text, true) }) { Text("Save as a copy") } },
                        dismissButton = { TextButton({ vm.clash = false }) { Text("Cancel") } },
                    )
                }
            }
        }
    }

    private fun editor(context: Context, ink: Int) = EditText(context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        // The view model and the draft keep the text; a long one doesn't fit into Android's saved state.
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setHorizontallyScrolling(false)
        gravity = Gravity.TOP or Gravity.START
        background = null
        setTextColor(ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        val edge = (16 * resources.displayMetrics.density).toInt()
        setPadding(edge, edge, edge, edge)
        setText(vm.start)
        doAfterTextChanged { vm.isChanged = true }
        if (vm.start.isEmpty()) requestFocus()
        box = this
    }

    override fun onStop() {
        vm.keepDraft(text)
        super.onStop()
    }

    companion object {
        private const val PATH = "path"

        /** Text that people write themselves. Office files need another kind of editor. */
        private val EDITABLE = setOf(
            "", "txt", "text", "md", "markdown", "log", "json", "xml", "yaml", "yml", "ini", "conf", "cfg", "toml", "properties", "srt", "vtt",
            "csv", "tsv", "sql", "sh", "bat", "py", "js", "ts", "kt", "java", "c", "cpp", "h", "cs", "go", "php", "rb", "css", "html", "htm", "nfo",
        )

        fun canEdit(extension: String) = extension in EDITABLE

        fun open(context: Context, path: String) = context.startActivity(Intent(context, EditActivity::class.java).putExtra(PATH, path))
    }
}
