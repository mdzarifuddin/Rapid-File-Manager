package app.filemanagerpro.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanagerpro.Content
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.ArchiveNames
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.Names
import java.io.IOException

/** Looks inside a ZIP without unpacking it. */
@Composable
fun ZipScreen(vm: MainViewModel, screen: Screen.Zip, padding: PaddingValues, onExtract: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(padding)) {
        when (val content = vm.content) {
            Content.Loading -> SlowLoading()
            is Content.Failed -> Notice("This archive can't be opened", content.reason, "Try again", vm::refresh)
            is Content.Ready -> {
                Text(
                    (listOf(screen.path.substringAfterLast('/')) + screen.folder.split('/').filter { it.isNotEmpty() }).joinToString("  >  "),
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
                if (content.items.isEmpty()) Box(Modifier.weight(1f)) { Notice("Nothing here", null) }
                else Files(vm.gridView, Modifier.weight(1f)) {
                    items(content.items, key = { it.path }) { f ->
                        val open = { if (f.isDirectory) vm.open(Screen.Zip(screen.path, f.path)) else onOpen(f.path) }
                        val detail = if (f.isDirectory) "Folder" else context.bytes(f.size)
                        FileItem(vm.gridView, f, detail, detail, false, open)
                    }
                }
                Button(onExtract, Modifier.fillMaxWidth().padding(16.dp).height(48.dp), shape = MaterialTheme.shapes.small) { Text("Extract all") }
            }
        }
    }
}

@Composable
fun ExtractDialog(vm: MainViewModel, zip: String, onDismiss: () -> Unit, onDone: (String?, Boolean) -> Unit) {
    var needsPassword by remember { mutableStateOf<Boolean?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf(vm.passwordFor(zip).orEmpty()) }
    LaunchedEffect(zip) {
        try {
            needsPassword = vm.readZip(zip).needsPassword
        } catch (e: IOException) {
            problem = e.message ?: "This archive can't be opened"
        }
    }
    val name = zip.substringAfterLast('/')
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Extract $name", style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (problem == null) {
                    Choice("To a new folder, \"${ArchiveNames.stem(name)}\"", newFolder) { newFolder = true }
                    Choice("Here, next to the archive", !newFolder) { newFolder = false }
                    if (needsPassword == true) PasswordField(password, "Password") { password = it }
                }
            }
        },
        confirmButton = {
            val ready = needsPassword == false || (needsPassword == true && password.isNotEmpty())
            TextButton({ onDone(password.takeIf { needsPassword == true }, newFolder) }, enabled = ready) { Text("Extract") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun CompressDialog(entries: List<FileEntry>, taken: Set<String>, onDismiss: () -> Unit, onDone: (String, String?) -> Unit) {
    val first = entries.first()
    val suggestion = remember {
        val single = if (first.isDirectory) first.name else first.name.substringBeforeLast('.').ifEmpty { first.name }
        val base = if (entries.size == 1) single else first.path.substringBeforeLast('/').substringAfterLast('/').takeIf { it != "0" } ?: "Files"
        generateSequence(0) { it + 1 }.map { if (it == 0) base else "$base ($it)" }.first { "$it.zip".lowercase() !in taken }
    }
    var name by remember { mutableStateOf(suggestion) }
    var password by remember { mutableStateOf("") }
    val full = name.trim().removeSuffix(".zip") + ".zip"
    val problem = when {
        full == ".zip" -> "Enter a name"
        full.lowercase() in taken -> "This name is already used here"
        else -> Names.problem(full)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compress ${MainViewModel.items(entries.size)}", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    name,
                    { name = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    suffix = { Text(".zip") },
                    isError = problem != null,
                    supportingText = { Text(problem.orEmpty()) },
                    singleLine = true,
                )
                PasswordField(password, "Password (optional)") { password = it }
                if (password.isNotEmpty()) {
                    Text("Keep this password safe. Files can't be recovered without it, and their names stay visible.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton({ onDone(full, password.ifEmpty { null }) }, enabled = problem == null) { Text("Compress") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PasswordDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("This ZIP is protected", style = MaterialTheme.typography.titleLarge) },
        text = { PasswordField(password, "Password") { password = it } },
        confirmButton = { TextButton({ onDone(password) }, enabled = password.isNotEmpty()) { Text("Open") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            SymbolButton(if (shown) R.drawable.ic_visibility_off else R.drawable.ic_visibility, if (shown) "Hide password" else "Show password", { shown = !shown })
        },
    )
}

@Composable
private fun Choice(label: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, onClick)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
