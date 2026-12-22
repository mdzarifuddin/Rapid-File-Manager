package app.filemanagerpro.ui

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.engine.DuplicateGroup
import app.filemanagerpro.engine.Vault
import app.filemanagerpro.engine.VaultItem
import app.filemanagerpro.internalRoot

/** Keeps this screen out of screenshots and the list of recent apps. */
@Composable
private fun Private() {
    val activity: Activity? = LocalActivity.current
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!(activity?.application as app.filemanagerpro.App).guard.isOn) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
fun VaultScreen(vm: MainViewModel, padding: PaddingValues) {
    Private()
    val recovery = vm.newRecoveryKey
    val items = vm.vaultItems
    Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
        when {
            recovery != null -> RecoveryKey(recovery, vm::recoveryKeyNoted)
            vm.vaultState == null -> SlowLoading()
            vm.vaultState == Vault.State.DAMAGED ->
                Notice("The vault's key file is missing", "The encrypted files are still here, but they can't be opened without it.")
            vm.vaultState == Vault.State.NONE -> SetUp(vm)
            !vm.vaultOpen -> Locked(vm)
            items == null -> SlowLoading()
            else -> Inside(vm, items)
        }
    }
}

@Composable
private fun Page(title: String, text: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun MainButton(label: String, enabled: Boolean, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(48.dp), enabled = enabled, shape = MaterialTheme.shapes.small) { Text(label) }

@Composable
private fun PinField(value: String, label: String, enabled: Boolean = true, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    OutlinedTextField(
        value,
        { text -> onChange(text.filter { it in '0'..'9' }.take(16)) },
        Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

@Composable
private fun Problem(text: String?) {
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/** Two matching entries, or null. */
@Composable
private fun NewPin(onPin: (String?) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val tell = { onPin(first.takeIf { it.length >= Vault.MIN_PIN && it == second }) }
    PinField(first, "PIN, at least ${Vault.MIN_PIN} digits") { first = it; tell() }
    PinField(second, "Same PIN again") { second = it; tell() }
    if (second.length >= first.length && second.isNotEmpty() && first != second) Problem("The two PINs are different")
}

@Composable
private fun SetUp(vm: MainViewModel) {
    var pin by remember { mutableStateOf<String?>(null) }
    Page("Private vault", "Files in the vault are encrypted and leave the gallery and all other apps. They open only here, with your PIN. Choose one that differs from your phone's.") {
        NewPin { pin = it }
        Problem(vm.vaultProblem)
        MainButton(if (vm.vaultBusy) "Setting up…" else "Create vault", pin != null && !vm.vaultBusy) { pin?.let(vm::createVault) }
    }
}

@Composable
private fun RecoveryKey(key: String, onDone: () -> Unit) {
    var noted by remember { mutableStateOf(false) }
    Page(
        "Write down your recovery key",
        "You need it if you forget the PIN, reinstall this app or change phones. It is shown only now. Without the PIN and this key, nobody can open your files, not even you.",
    ) {
        SelectionContainer {
            Text(key.chunked(15).joinToString("\n") { it.trim('-') }, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
        }
        Row(Modifier.fillMaxWidth().clickable { noted = !noted }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(noted, { noted = it })
            Text("I wrote it down and keep it safe", style = MaterialTheme.typography.bodyLarge)
        }
        MainButton("Continue", noted, onDone)
    }
}

@Composable
private fun Locked(vm: MainViewModel) {
    var pin by remember { mutableStateOf("") }
    var recovering by remember { mutableStateOf(false) }
    if (recovering) {
        var key by remember { mutableStateOf("") }
        var newPin by remember { mutableStateOf<String?>(null) }
        Page("Use your recovery key", "Enter the key you wrote down and choose a new PIN.") {
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Recovery key") })
            NewPin { newPin = it }
            Problem(vm.vaultProblem)
            MainButton("Open vault", newPin != null && key.isNotBlank() && !vm.vaultBusy) { newPin?.let { vm.recoverVault(key, it) } }
            TextButton({ recovering = false; vm.vaultProblem = null }) { Text("Back to PIN") }
        }
        return
    }
    val waiting = vm.toVault.size
    Page("Private vault", if (waiting > 0) "Enter your PIN to add ${MainViewModel.items(waiting)}." else "Enter your PIN.") {
        val go = { if (pin.length >= Vault.MIN_PIN && !vm.vaultBusy) vm.unlockVault(pin) { pin = "" } }
        PinField(pin, "PIN", onDone = go) { pin = it }
        Problem(vm.vaultProblem)
        MainButton(if (vm.vaultBusy) "Checking…" else "Open", pin.length >= Vault.MIN_PIN && !vm.vaultBusy, go)
        TextButton({ recovering = true; vm.vaultProblem = null }) { Text("Forgot your PIN?") }
    }
}

@Composable
private fun Inside(vm: MainViewModel, items: List<VaultItem>) {
    val context = LocalContext.current
    val ticked = remember(items) { mutableStateMapOf<String, VaultItem>() }
    var deleting by remember { mutableStateOf(false) }
    if (items.isEmpty()) {
        Notice("The vault is empty", "Hold files in any folder, tap More and choose Move to vault.")
        return
    }
    Column(Modifier.fillMaxSize()) {
        Files(vm.gridView, Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                val tick = { if (ticked.remove(item.id) == null) ticked[item.id] = item }
                // Without its old path, so that no other file that is there now lends it a thumbnail.
                val shown = remember(item) { item.entry.copy(path = "") }
                FileItem(
                    vm.gridView,
                    shown,
                    "${context.bytes(item.entry.size)}  ·  ${day(item.entry.modified)}",
                    context.bytes(item.entry.size),
                    item.id in ticked,
                    { if (ticked.isEmpty()) vm.openFromVault(item) else tick() },
                    tick,
                )
            }
        }
        if (ticked.isEmpty()) {
            Text(
                "Hold a file to take it out or delete it",
                Modifier.fillMaxWidth().padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ deleting = true }, Modifier.weight(1f).height(48.dp), shape = MaterialTheme.shapes.small) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                Button({ vm.takeOutOfVault(ticked.values.toList()) }, Modifier.weight(1f).height(48.dp), shape = MaterialTheme.shapes.small) { Text("Take out ${ticked.size}") }
            }
        }
    }
    if (deleting) {
        ConfirmDeleteDialog(ticked.size, { deleting = false }) {
            deleting = false
            vm.deleteFromVault(ticked.values.toList())
        }
    }
}

@Composable
fun ChangePinDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change vault PIN", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NewPin { pin = it }
                Text("Your recovery key stays the same.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ pin?.let(vm::changeVaultPin); onDismiss() }, enabled = pin != null) { Text("Change") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Copies are ticked, the oldest of each group is not. At least one file of every group always stays. */
@Composable
fun DuplicatesScreen(vm: MainViewModel, padding: PaddingValues, openFile: (app.filemanagerpro.engine.FileEntry) -> Unit) {
    val context = LocalContext.current
    val groups = vm.duplicates
    if (groups == null) {
        Column(Modifier.padding(padding)) {
            SlowLoading()
            val (done, total) = vm.duplicateProgress
            Text(
                if (total == 0) "Looking through your files…" else "Comparing files: $done of $total",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }
    if (groups.isEmpty()) {
        Notice("No duplicate files", "Every file here is different.")
        return
    }
    val ticked = remember(groups) { mutableStateListOf<String>().apply { groups.forEach { g -> g.files.drop(1).mapTo(this) { it.path } } } }
    // A set for the many lookups while drawing.
    val chosen = ticked.toHashSet()
    val size = groups.sumOf { g -> g.files.count { it.path in chosen } * g.size }

    fun tick(group: DuplicateGroup, path: String) {
        when {
            path in chosen -> ticked.remove(path)
            group.files.count { it.path !in chosen } > 1 -> ticked.add(path)
            else -> vm.say("One copy always stays")
        }
    }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Files(vm.gridView, Modifier.weight(1f)) {
            wide("about") {
                Text(
                    "Ticked copies go to the recycle bin. Hold a file to open it.",
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (g in groups) {
                wide(g.files.first().path + "/") {
                    Text(
                        "${g.files.size} copies  ·  ${context.bytes(g.size)} each",
                        Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                items(g.files, key = { it.path }) { f ->
                    val place = f.path.substringBeforeLast('/').removePrefix(internalRoot).trimStart('/').ifEmpty { "Internal storage" }
                    FileItem(vm.gridView, f, place, place.substringAfterLast('/'), f.path in chosen, { tick(g, f.path) }, { openFile(f) })
                }
            }
        }
        Button(
            { vm.removeDuplicates(groups, chosen) },
            Modifier.fillMaxWidth().padding(16.dp).height(48.dp),
            enabled = chosen.isNotEmpty(),
            shape = MaterialTheme.shapes.small,
        ) { Text(if (chosen.isEmpty()) "Nothing selected" else "Remove ${MainViewModel.items(chosen.size)}  ·  ${context.bytes(size)}") }
    }
}
