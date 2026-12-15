package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravijol1.ibuprofen.data.*
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
internal fun PeriodCell.WithLessons.periodTimeLabel(): String =
    if (timeRange.start == timeRange.endInclusive) "Time unavailable"
    else "${timeRange.start.format(clockFormat)} – ${timeRange.endInclusive.format(clockFormat)}"

private val dateFormat = DateTimeFormatter.ofPattern("EEE, d MMM")

@Composable
internal fun DayAgenda(day: TimetableDay, now: ZonedDateTime, modifier: Modifier,
    showClasses: Boolean = false, events: List<MobileEvent> = emptyList(),
    original: TimetableDay? = null, reviewGroups: (() -> Unit)? = null) {
    val entries = remember(day, events) { personalScheduleTimeline(day, events) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val today = day.date == now.toLocalDate()
    val focus = if (today) scheduleFocus(entries, now.toLocalTime()) else null
    val end = remember(entries) { entries.filter { it.scheduled }.maxOfOrNull { it.endTime!! } }
    var selected by remember(entries) { mutableStateOf<PersonalScheduleEntry?>(null) }

    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(day.date.format(dateFormat), style = MaterialTheme.typography.titleSmall)
                if (end != null) Text(if (today && focus == null) "Finished for today" else "Ends ${end.format(clockFormat)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (focus != null) {
                val entry = entries[focus.index]
                val title = when (entry) {
                    is PersonalScheduleEntry.Lesson -> entry.cell.lessons.first { !it.isCancelled }.let {
                        it.subjectCode?.takeIf(String::isNotBlank) ?: it.subjectTitle ?: "Lesson"
                    }
                    is PersonalScheduleEntry.Event -> entry.event.shortTitle ?: entry.event.title ?: "Event"
                }
                val time = when {
                    focus.active -> "${focus.minutes} min left"
                    focus.minutes < 60 -> "in ${focus.minutes} min"
                    else -> entry.startTime.format(clockFormat)
                }
                TextButton(onClick = { scope.launch { list.animateScrollToItem(focus.index) } },
                    modifier = Modifier.weight(1.7f, fill = false)) {
                    Text(if (focus.active) "Now · $title" else "Next · $title", Modifier.weight(1f, fill = false),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(" · $time")
                    Icon(painterResource(R.drawable.ic_next), "Jump to activity", Modifier.size(16.dp))
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            itemsIndexed(entries, key = { index, entry -> when (entry) {
                is PersonalScheduleEntry.Event -> "event:${entry.event.slug}"
                is PersonalScheduleEntry.Lesson -> "lesson:$index:${entry.cell.periodNumber}:${entry.cell.timeRange}"
            } }) { index, entry ->
                val active = focus?.active == true && index == focus.index
                AgendaCard(entry, if (active) now else null, showClasses) { selected = entry }
            }
            if (entries.isEmpty()) item {
                val hidden = original?.lessonsByPeriod.orEmpty().any { it is PeriodCell.WithLessons && it.lessons.isNotEmpty() }
                if (hidden && reviewGroups != null) EmptyNotice("Lessons hidden", "Your group choices hide all lessons for this day.",
                    "Review groups", reviewGroups)
                else EmptyNotice("No lessons scheduled", "Try another day or week.")
            }
        }
    }
    selected?.let { entry ->
        val allDay = entry is PersonalScheduleEntry.Event && entry.event.isAllDay
        val start = entry.startTime.takeUnless { allDay || it == java.time.LocalTime.MAX }
        val activity = WeeklyActivity("selected", day.date, entry, start?.toSecondOfDay()?.div(60),
            entry.endTime?.toSecondOfDay()?.div(60), allDay)
        WeeklyActivityDetails(listOf(activity), showClasses) { selected = null }
    }
}

@Composable
private fun AgendaCard(entry: PersonalScheduleEntry, activeAt: ZonedDateTime?, showClasses: Boolean, open: () -> Unit) {
    val event = (entry as? PersonalScheduleEntry.Event)?.event
    val cell = (entry as? PersonalScheduleEntry.Lesson)?.cell
    val color = when {
        activeAt != null -> MaterialTheme.colorScheme.primaryContainer
        event != null -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    Card(onClick = open, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = color)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
                    Text(cell?.periodNumber?.toString() ?: "Event", Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelLarge)
                }
                val time = when {
                    event?.isAllDay == true -> "All day"
                    event != null -> "${event.from} – ${event.to}"
                    else -> requireNotNull(cell).periodTimeLabel()
                }
                Text(time, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                if (activeAt != null) Text("Now", style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_next), null, Modifier.size(16.dp))
            }
            cell?.lessons?.forEachIndexed { index, lesson ->
                if (index > 0) HorizontalDivider()
                if (showClasses) lesson.sourceClassLabel?.takeIf(String::isNotBlank)?.let { label ->
                    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                AgendaSubject(lesson.subjectTitle ?: lesson.subjectCode ?: "Lesson", lesson.room, lesson.isCancelled)
                val details = listOfNotNull(lesson.teacherFullName ?: lesson.teacher, lesson.groupLabel).joinToString(" · ")
                if (details.isNotBlank()) Text(details, style = MaterialTheme.typography.bodySmall)
                LessonFlags(lesson)
            }
            if (event != null) {
                AgendaSubject(event.title ?: event.shortTitle ?: "School event", event.classroom, event.isCancelled)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (event.isCancelled) LessonFlag("Cancelled", MaterialTheme.colorScheme.error)
                    if (event.evaluation != null) LessonFlag("Assessment", MaterialTheme.colorScheme.error)
                    if (!event.homework.isNullOrEmpty()) LessonFlag("Homework", MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (activeAt != null) {
            val start = entry.startTime.toSecondOfDay()
            val duration = entry.endTime!!.toSecondOfDay() - start
            LinearProgressIndicator(progress = { (activeAt.toLocalTime().toSecondOfDay() - start).toFloat() / duration },
                modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun AgendaSubject(title: String, room: String?, cancelled: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            textDecoration = if (cancelled) TextDecoration.LineThrough else TextDecoration.None)
        if (!room.isNullOrBlank()) Text("Room $room", Modifier.widthIn(max = 112.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}
