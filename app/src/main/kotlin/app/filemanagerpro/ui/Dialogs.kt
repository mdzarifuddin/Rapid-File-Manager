package app.filemanagerpro.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.Question
import app.filemanagerpro.engine.BatchRename
import app.filemanagerpro.engine.ConflictChoice
import app.filemanagerpro.engine.Failure
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.Names

/** Used for both "New folder" and "Rename". Selects the name but not the extension. */
@Composable
fun NameDialog(
    title: String,
    confirm: String,
    initial: String,
    keepExtension: Boolean,
    taken: Set<String>,
    onDismiss: () -> Unit,
    renaming: Boolean = false,
    onDone: (String) -> Unit,
) {
    val end = if (keepExtension) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, end))) }
    val name = value.text.trim()
    val isOwnName = renaming && name.equals(initial, ignoreCase = true)
    val exists = !isOwnName && name.lowercase() in taken
    val problem = if (exists) "This name is already used here" else Names.problem(name)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text("Name") },
                isError = problem != null && name.isNotEmpty(),
                supportingText = { Text(if (name.isEmpty()) "" else problem.orEmpty()) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (problem == null) onDone(name) }),
            )
        },
        confirmButton = { TextButton({ onDone(name) }, enabled = problem == null) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Numbers, replaces or adds text in many names at once, with a look at the result first. */
@Composable
fun RenameManyDialog(entries: List<FileEntry>, taken: Set<String>, onDismiss: () -> Unit, onDone: (BatchRename.Rule) -> Unit) {
    var way by remember { mutableStateOf(0) }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val rule = when (way) {
        0 -> BatchRename.Rule.Number(first, second.toIntOrNull() ?: 1)
        1 -> BatchRename.Rule.Replace(first, second)
        else -> BatchRename.Rule.Add(first, second)
    }
    val names = remember(rule) { BatchRename.names(entries, rule) }
    val changed = names.zip(entries).any { (n, e) -> n != e.name }
    val problem = remember(rule) { if (way == 0 && first.isBlank()) "" else BatchRename.problem(entries, names, taken) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename ${MainViewModel.items(entries.size)}", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Number", "Replace", "Add").forEachIndexed { i, label ->
                        FilterChip(way == i, { way = i; first = ""; second = "" }, { Text(label) })
                    }
                }
                val labels = listOf("New name" to "Start at (1)", "Find" to "Replace with", "Before the name" to "After the name")[way]
                OutlinedTextField(first, { first = it }, Modifier.fillMaxWidth(), label = { Text(labels.first) }, singleLine = true)
                OutlinedTextField(
                    second,
                    { second = if (way == 0) it.filter { c -> c in '0'..'9' }.take(6) else it },
                    Modifier.fillMaxWidth(),
                    label = { Text(labels.second) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = if (way == 0) KeyboardType.Number else KeyboardType.Text),
                )
                if (!problem.isNullOrEmpty()) Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                else if (changed && problem == null) {
                    entries.zip(names).take(3).forEach { (e, n) ->
                        Text("${e.name}  →  $n", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDone(rule) }, enabled = changed && problem == null) { Text("Rename") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConflictDialog(question: Question) {
    val conflict = question.conflict
    var forAll by remember(question) { mutableStateOf(false) }
    val bothFiles = !conflict.source.isDirectory && !conflict.existing.isDirectory
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("This name is already used here", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(conflict.source.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Version("Already here", conflict.existing)
                Version("Incoming", conflict.source)
                Row(
                    Modifier.fillMaxWidth().clickable { forAll = !forAll },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(forAll, { forAll = it })
                    Text("Do the same for all", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Row {
                TextButton({ question.answer(ConflictChoice.SKIP, forAll) }) { Text("Skip") }
                if (bothFiles) TextButton({ question.answer(ConflictChoice.REPLACE, forAll) }) { Text("Replace") }
                TextButton({ question.answer(ConflictChoice.KEEP_BOTH, forAll) }) { Text("Keep both") }
            }
        },
    )
}

@Composable
private fun Version(label: String, entry: FileEntry) {
    val context = LocalContext.current
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        val size = if (entry.isDirectory) "Folder" else context.bytes(entry.size)
        Text("$size  ·  ${dayTime(entry.modified)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun DetailsDialog(entries: List<FileEntry>, vm: MainViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var total by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    LaunchedEffect(entries) { total = vm.measure(entries) }
    val single = entries.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(single?.name ?: MainViewModel.items(entries.size), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Fact("Size", total?.let { context.bytes(it.first) } ?: "Counting…")
                if (single == null || single.isDirectory) Fact("Files", total?.second?.toString() ?: "Counting…")
                if (single != null) {
                    Fact("Changed", dayTime(single.modified))
                    Fact("Location", single.path.substringBeforeLast('/'))
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun FailuresDialog(failures: List<Failure>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("${MainViewModel.items(failures.size)} couldn't be processed", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(failures) { f ->
                    Column {
                        if (f.path.isNotEmpty()) {
                            Text(f.path.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Text(f.reason, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
fun ConfirmDeleteDialog(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${MainViewModel.items(count)} for good?", style = MaterialTheme.typography.titleLarge) },
        confirmButton = {
            TextButton(onConfirm) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Back on Home would otherwise close the app at once, which is easy to do by accident. */
@Composable
fun ExitDialog(working: Boolean, onStay: () -> Unit, onExit: (dontAskAgain: Boolean) -> Unit) {
    var dontAsk by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text("Exit Rapid File Manager?", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                if (working) {
                    Text("The current task keeps running in the background.", style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = if (working) 12.dp else 0.dp)
                        .toggleable(dontAsk, role = Role.Checkbox) { dontAsk = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(dontAsk, null)
                    Text("Don't ask again", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton({ onExit(dontAsk) }) { Text("Exit") } },
        dismissButton = { TextButton(onStay) { Text("Cancel") } },
    )
}
