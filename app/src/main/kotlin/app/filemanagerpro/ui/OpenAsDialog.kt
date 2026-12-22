package app.filemanagerpro.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.filemanagerpro.R

/** The ways a file can be opened whatever its name says, for files with a wrong or missing extension. */
enum class OpenAs(val label: String, @DrawableRes val icon: Int) {
    TEXT("Text", R.drawable.ic_description),
    VIDEO("Video", R.drawable.ic_movie),
    MUSIC("Music", R.drawable.ic_music_note),
    PICTURE("Picture", R.drawable.ic_image),
    PDF("PDF", R.drawable.ic_picture_as_pdf_fill),
    DOCUMENT("Document or e-book", R.drawable.ic_description_fill),
    ARCHIVE("Archive", R.drawable.ic_folder_zip),
    OTHER("Another app", R.drawable.ic_open_in_new),
}

/**
 * Picks how to open [name]. With [extension] set, "Always" makes it the default for that kind of file,
 * and an existing default ([current]) can be cleared.
 */
@Composable
fun OpenAsDialog(name: String, extension: String, current: OpenAs?, onDismiss: () -> Unit, onClearDefault: () -> Unit, onPick: (OpenAs, always: Boolean) -> Unit) {
    var always by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open as", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                Column(Modifier.padding(top = 8.dp)) {
                    for (way in OpenAs.entries) {
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clickable { onPick(way, always) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(way.icon), null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                            Text(way.label, Modifier.padding(start = 16.dp).weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (way == current) Text("Default", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (extension.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().toggleable(always, role = Role.Checkbox) { always = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(always, null)
                        Text("Always open .$extension files this way", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
        dismissButton = { if (current != null) TextButton(onClearDefault) { Text("Clear default") } },
    )
}
