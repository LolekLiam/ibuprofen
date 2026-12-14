package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun ActionIcon(icon: Int, label: String, enabled: Boolean = true, click: () -> Unit) {
    IconButton(onClick = click, enabled = enabled) { Icon(painterResource(icon), label) }
}

internal val LocalNotices = compositionLocalOf<SnackbarHostState?> { null }

@Composable
internal fun BriefNotice(message: String?) {
    val host = LocalNotices.current
    LaunchedEffect(message, host) {
        if (message != null) host?.showSnackbar(message)
    }
}

@Composable
internal fun SyncIcon(saved: Long, offline: Boolean, failed: Boolean) {
    BriefNotice(if (!offline && failed) "Couldn’t refresh. Showing saved data." else null)
    if (!offline && !failed) return
    var open by remember { mutableStateOf(false) }
    Box {
        ActionIcon(if (offline) R.drawable.ic_offline else R.drawable.ic_info, savedLabel(saved, offline)) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(savedLabel(saved, offline), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun <T> WeekBar(weeks: Map<LocalDate, T>, selected: LocalDate?, label: String,
    previous: T?, next: T?, select: (T) -> Unit, today: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(R.drawable.ic_previous, "Previous week", previous != null) { previous?.let(select) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            WeekCalendarLabel(weeks, selected, select, label)
        }
        if (today != null) TextButton(onClick = today, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Today") }
        ActionIcon(R.drawable.ic_next, "Next week", next != null) { next?.let(select) }
    }
}

@Composable
internal fun ExpandRow(title: String, expanded: Boolean, value: String = "", click: () -> Unit) {
    Surface(onClick = click, color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall)
            Icon(painterResource(if (expanded) R.drawable.ic_expand_more else R.drawable.ic_next),
                if (expanded) "Collapse" else "Expand")
        }
    }
}
