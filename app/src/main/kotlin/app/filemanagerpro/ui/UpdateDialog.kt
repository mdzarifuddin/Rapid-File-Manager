package app.filemanagerpro.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.filemanagerpro.Update

/** Offers a new version, then shows its download. Android itself asks once more before installing. */
@Composable
fun UpdateDialog(update: Update, progress: Float?, onUpdate: () -> Unit, onLater: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val downloading = progress != null
    AlertDialog(
        onDismissRequest = { if (!downloading) onLater() },
        properties = DialogProperties(dismissOnClickOutside = !downloading),
        title = { Text("Version ${update.version} is available", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                if (downloading) {
                    Text("Downloading${if (update.size > 0) ", ${context.bytes(update.size)}" else ""}", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(top = 16.dp))
                } else {
                    if (update.notes.isNotEmpty()) {
                        Text(
                            update.notes,
                            Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Text(
                        "Your files and settings stay as they are.",
                        Modifier.padding(top = if (update.notes.isEmpty()) 0.dp else 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { if (!downloading) TextButton(onUpdate) { Text("Update") } },
        dismissButton = { if (downloading) TextButton(onCancel) { Text("Cancel") } else TextButton(onLater) { Text("Later") } },
    )
}
