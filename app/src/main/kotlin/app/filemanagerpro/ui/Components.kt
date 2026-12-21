package app.filemanagerpro.ui

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanagerpro.R
import app.filemanagerpro.engine.FileEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DayFormat = DateTimeFormatter.ofPattern("d MMM yyyy")
private val DayTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")

fun day(millis: Long): String = DayFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
fun dayTime(millis: Long): String = DayTimeFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
fun Context.bytes(n: Long): String = Formatter.formatShortFileSize(this, n)

@Composable
fun Symbol(@DrawableRes id: Int, description: String?, tint: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier) {
    Icon(painterResource(id), description, modifier.size(24.dp), tint)
}

@Composable
fun SymbolButton(@DrawableRes id: Int, description: String, onClick: () -> Unit) {
    // Follows the colour of the bar it sits in.
    IconButton(onClick) { Symbol(id, description, LocalContentColor.current) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    entry: FileEntry,
    detail: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClickLabel = "Select", onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (isSelected) {
            Box(Modifier.size(44.dp), Alignment.Center) { Symbol(R.drawable.ic_check_circle_fill, null, colors.primary) }
        } else {
            FileMark(entry)
        }
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (entry.isHidden) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileCell(entry: FileEntry, isSelected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClickLabel = "Select", onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            FileMark(entry, 60.dp)
            if (isSelected) {
                Box(Modifier.align(Alignment.BottomEnd).background(colors.surfaceContainer, CircleShape)) {
                    Symbol(R.drawable.ic_check_circle_fill, null, colors.primary)
                }
            }
        }
        Text(
            entry.name,
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (entry.isHidden) colors.onSurfaceVariant else colors.onSurface,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun fileDetail(entry: FileEntry): String {
    val context = LocalContext.current
    return remember(entry) {
        if (entry.isDirectory) day(entry.modified) else "${context.bytes(entry.size)}  ·  ${day(entry.modified)}"
    }
}

/** Empty and error states. */
@Composable
fun Notice(title: String, text: String?, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) {
            Text(
                text,
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) TextButton(onAction, Modifier.padding(top = 8.dp)) { Text(action) }
    }
}
