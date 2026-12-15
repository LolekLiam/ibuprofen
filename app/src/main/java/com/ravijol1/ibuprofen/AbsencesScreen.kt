package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ravijol1.ibuprofen.data.*
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.YearMonth

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AbsencesScreen(auth: AuthRepository, profile: ProfileUi, foregroundRevision: Int,
    onBack: () -> Unit, onSessionExpired: () -> Unit) {
    var viewing by rememberSaveable(profile.selected?.uuid) { mutableStateOf<String?>(null) }
    val student = profile.profiles.firstOrNull { it.uuid == viewing } ?: profile.selected
    val offline = LocalOffline.current
    var history by remember(student?.uuid) { mutableStateOf<List<AbsenceDay>?>(null) }
    var error by remember(student?.uuid) { mutableStateOf<String?>(null) }
    var saved by remember(student?.uuid) { mutableLongStateOf(0) }
    var busy by remember(student?.uuid) { mutableStateOf(false) }
    var revision by remember(student?.uuid) { mutableIntStateOf(0) }
    var handled by remember(student?.uuid) { mutableIntStateOf(0) }
    LaunchedEffect(student?.uuid, foregroundRevision, revision) {
        val uuid = student?.uuid ?: return@LaunchedEffect
        val manual = revision != handled
        handled = revision
        busy = true
        error = null
        try {
            if (history == null) history = auth.cachedAbsences(uuid)
            saved = auth.savedAt("absences:$uuid")
            if (!manual && history != null && CachePolicy.fresh(saved, CachePolicy.PERSONAL)) return@LaunchedEffect
            history = auth.getAbsences(uuid)
            saved = auth.savedAt("absences:$uuid")
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionExpiredException) {
            onSessionExpired()
        } catch (e: Exception) {
            error = if (e is MobileApiException || e is MobileProtocolException) e.message
                else "Couldn’t load absences. Check your connection and try again."
        } finally {
            busy = false
        }
    }

    val loaded = history
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(R.drawable.ic_previous, "Back to Account", click = onBack)
            Box(Modifier.weight(1f)) {
                ScreenTitle("Absences", onRefresh = if (student != null) ({ revision++ }) else null, loading = busy) {
                    if (loaded != null) SyncIcon(saved, offline, error != null)
                }
            }
        }
        if (student == null) {
            StudentSelector(profile)
        } else {
            if (profile.profiles.size > 1) {
                var chooseStudent by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { chooseStudent = true }) {
                        Text(student.displayName ?: student.className ?: "Choose student")
                        Icon(painterResource(R.drawable.ic_expand_more), "Switch student")
                    }
                    DropdownMenu(expanded = chooseStudent, onDismissRequest = { chooseStudent = false }) {
                        profile.profiles.forEach { child ->
                            DropdownMenuItem(text = { Text(child.displayName ?: child.className ?: "Student") }, onClick = {
                                viewing = child.uuid
                                chooseStudent = false
                            })
                        }
                    }
                }
            }
            if (loaded == null) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { ErrorNotice(it) { revision++ } }
            } else {
                key(student.uuid) { AbsenceHistory(loaded, student.schoolYear) }
            }
        }
    }
}

@Composable
private fun statusColor(status: AbsenceStatus?) = when (status) {
    AbsenceStatus.Excused -> MaterialTheme.colorScheme.primary
    AbsenceStatus.Unexcused -> MaterialTheme.colorScheme.error
    AbsenceStatus.Unprocessed -> MaterialTheme.colorScheme.tertiary
    null -> MaterialTheme.colorScheme.onSurface
}

@Composable
private fun AbsenceHistory(days: List<AbsenceDay>, schoolYear: String?) {
    if (days.isEmpty()) {
        EmptyNotice("No absences", "No missed lessons have been recorded this school year.")
        return
    }
    var filter by rememberSaveable { mutableStateOf<AbsenceStatus?>(null) }
    val totals = remember(days) {
        AbsenceStatus.entries.associateWith { status -> days.sumOf { it.hours(status).toLong() } }
    }
    val months = remember(days, filter) {
        days.filter { day -> filter?.let { day.hours(it) > 0 } ?: true }
            .groupBy { YearMonth.from(LocalDate.parse(it.date)) }
    }
    val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy")
    val dateFormat = DateTimeFormatter.ofPattern("EEE, d MMM")
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(listOfNotNull("Missed lessons", schoolYear).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val choices = listOf(null) + AbsenceStatus.entries
            choices.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { status ->
                        val count = if (status == null) totals.values.sum() else totals.getValue(status)
                        FilterChip(selected = status == filter, modifier = Modifier.weight(1f),
                            onClick = { filter = status.takeUnless { it == filter } },
                            label = {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(status?.label ?: "All", Modifier.weight(1f))
                                    Text(count.toString(), style = MaterialTheme.typography.titleSmall, color = statusColor(status))
                                }
                            })
                    }
                }
            }
        }
        if (months.isEmpty()) item {
            EmptyNotice("No ${filter?.label?.lowercase()} absences", "Try another filter.",
                "Show all", { filter = null })
        }
        months.forEach { (month, entries) ->
            item {
                Text(month.format(monthFormat), Modifier.padding(top = 16.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            items(entries) { day ->
                AbsenceRow(day, filter, dateFormat)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun AbsenceRow(day: AbsenceDay, filter: AbsenceStatus?, dateFormat: DateTimeFormatter) {
    var expanded by rememberSaveable(day.date, filter) { mutableStateOf(false) }
    val lessons = remember(day, filter) { day.lessonsFor(filter) }
    val count = filter?.let(day::hours) ?: day.total ?: 0
    val canExpand = lessons.isNotEmpty()
    val action = if (canExpand) Modifier.clickable { expanded = !expanded }.semantics {
        stateDescription = if (expanded) "Expanded" else "Collapsed"
    } else Modifier
    Row(Modifier.fillMaxWidth().then(action).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(LocalDate.parse(day.date).format(dateFormat), style = MaterialTheme.typography.titleMedium)
            if (filter == null) {
                val breakdown = AbsenceStatus.entries.filter { day.hours(it) > 0 }
                Text(breakdown.joinToString(" · ") { if (breakdown.size == 1) it.label else "${day.hours(it)} ${it.label.lowercase()}" },
                    style = MaterialTheme.typography.bodySmall, color = statusColor(breakdown.singleOrNull()))
            }
        }
        Text(if (count == 1) "1 lesson" else "$count lessons", style = MaterialTheme.typography.labelLarge)
        if (canExpand) Icon(painterResource(if (expanded) R.drawable.ic_expand_more else R.drawable.ic_next), null)
    }
    if (expanded && canExpand) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            lessons.forEach { lesson ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(listOfNotNull(lesson.from, lesson.to).joinToString("–"), style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.weight(1f)) {
                        Text(lesson.subject?.takeIf { it.isNotBlank() } ?: lesson.shortName ?: "Lesson",
                            style = MaterialTheme.typography.bodyMedium)
                        if (filter == null) Text(lesson.status?.label ?: "Status unavailable",
                            color = statusColor(lesson.status), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (lessons.size < count) Text("Some lesson details are unavailable.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
