package com.ravijol1.ibuprofen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.ZonedDateTime
import com.ravijol1.ibuprofen.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.jsoup.Jsoup

private fun timeLabel(minute: Int) = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)
private fun WeeklyActivity.title(): String = when (val value = entry) {
    is PersonalScheduleEntry.Lesson -> value.cell.lessons.joinToString(" / ") { it.subjectTitle ?: it.subjectCode ?: "Lesson" }
    is PersonalScheduleEntry.Event -> value.event.title ?: value.event.shortTitle ?: "School event"
}
private fun WeeklyActivity.shortTitle(): String = when (val value = entry) {
    is PersonalScheduleEntry.Lesson -> value.cell.lessons.joinToString("/") {
        it.subjectCode?.takeIf(String::isNotBlank) ?: it.subjectTitle?.split(Regex("\\s+"))?.mapNotNull { word -> word.firstOrNull() }
            ?.joinToString("")?.take(5)?.uppercase(Locale.ROOT) ?: "Lesson"
    }
    is PersonalScheduleEntry.Event -> value.event.shortTitle ?: value.event.title ?: "Event"
}
private fun WeeklyActivity.room(): String? = when (val value = entry) {
    is PersonalScheduleEntry.Lesson -> value.cell.lessons.mapNotNull { it.room }.distinct().joinToString(", ").takeIf(String::isNotBlank)
    is PersonalScheduleEntry.Event -> value.event.classroom
}
private fun WeeklyActivity.cancelled(): Boolean = when (val value = entry) {
    is PersonalScheduleEntry.Lesson -> value.cell.lessons.isNotEmpty() && value.cell.lessons.all { it.isCancelled }
    is PersonalScheduleEntry.Event -> value.event.isCancelled
}

@Composable
internal fun WeeklyScheduleGrid(schedule: PersonalSchedule, modifier: Modifier = Modifier, showClasses: Boolean = false,
    currentTime: ZonedDateTime? = null, settings: SettingsStore? = null, onDay: (LocalDate) -> Unit) {
    val layout = remember(schedule) { weeklyScheduleLayout(schedule) }
    val keys = remember(schedule.week) {
        schedule.week.days.flatMap { it.lessonsByPeriod }.filterIsInstance<PeriodCell.WithLessons>()
            .flatMap { it.lessons }.mapNotNull { it.weeklySubjectKey() }.toSet()
    }
    val saved = settings?.weeklySubjects.orEmpty()
    val slots = remember(keys, saved) { assignSubjectSlots(saved, keys) }
    if (settings != null && slots.size > saved.size) {
        LaunchedEffect(settings, keys) { settings.rememberWeeklySubjects(keys) }
    }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val swatches = remember(slots, dark) { slots.mapValues { subjectFill(it.value, dark) } }
    var selection by remember(schedule) { mutableStateOf<List<WeeklyActivity>?>(null) }
    val now = currentTime ?: rememberSchoolClock()
    val today = now.withZoneSameInstant(SCHOOL_ZONE).toLocalDate()
    val indicator = weeklyNowIndicator(layout, now)
    val colors = MaterialTheme.colorScheme
    val indicatorColor = colors.primary
    val periods = remember(layout) { layout.periodLabels() }
    val gridColor = colors.outlineVariant.copy(alpha = 0.75f)
    val separators = remember(layout, periods) {
        if (periods.isEmpty()) (layout.startMinute..layout.endMinute step 60).toList()
        else periods.map { it.first } + layout.columns.flatMap { it.blocks }.maxOf { it.endMinute }
    }
    val firstMinute = periods.firstOrNull()?.first ?: layout.startMinute
    val hourHeight = (if (showClasses) 100.dp else 80.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val minuteHeight = hourHeight / 60
    val gutter = 46.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    // This surface owns horizontal gestures, even though it only scrolls vertically.
    Column(modifier.fillMaxWidth().pointerInput(Unit) {
        detectHorizontalDragGestures { change, _ -> change.consume() }
    }) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(gutter))
            layout.columns.forEach { day ->
                val isToday = day.date == today
                Column(Modifier.weight(1f).padding(horizontal = 2.dp).heightIn(min = 56.dp)
                    .clickable(role = Role.Button, onClickLabel = "Open ${day.date}") { onDay(day.date) }
                    .semantics {
                        contentDescription = day.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))
                        if (isToday) stateDescription = "Today"
                    }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(day.date.format(DateTimeFormatter.ofPattern("EEE")),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.background(if (isToday) colors.primary else Color.Transparent, CircleShape)
                        .sizeIn(minWidth = 28.dp, minHeight = 28.dp), contentAlignment = Alignment.Center) {
                        Text(day.date.dayOfMonth.toString(), style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) colors.onPrimary else colors.onSurfaceVariant)
                    }
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (layout.columns.any { it.untimed.isNotEmpty() }) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("All day / other", Modifier.width(gutter).padding(end = 4.dp), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    layout.columns.forEach { day ->
                        Column(Modifier.weight(1f).padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            day.untimed.forEach { activity ->
                                WeeklyTile(listOf(activity), Modifier.fillMaxWidth().heightIn(min = 48.dp), showClasses, swatches) { selection = listOf(activity) }
                            }
                        }
                    }
                }
            }
            if (!layout.hasTimedActivities) {
                if (layout.columns.all { it.untimed.isEmpty() }) {
                    Surface(Modifier.fillMaxWidth().padding(vertical = 12.dp), shape = MaterialTheme.shapes.small) {
                        EmptyNotice("No lessons scheduled", "Try another week.")
                    }
                }
            } else {
                val lastBottom = layout.columns.flatMap { it.blocks }.maxOf { block ->
                    minuteHeight * (block.startMinute - firstMinute) +
                        (minuteHeight * (block.endMinute - block.startMinute)).coerceAtLeast(52.dp)
                }
                val height = maxOf(minuteHeight * (layout.endMinute - firstMinute) + 24.dp, lastBottom + 8.dp)
                Row(Modifier.fillMaxWidth().height(height)) {
                    Box(Modifier.width(gutter).fillMaxHeight()) {
                        if (periods.isEmpty()) {
                            for (minute in layout.startMinute..layout.endMinute step 60) {
                                Text(timeLabel(minute), Modifier.offset(y = minuteHeight * (minute - firstMinute)),
                                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
                            }
                        } else periods.forEach { (start, end) ->
                            Column(Modifier.offset(y = minuteHeight * (start - firstMinute))
                                .height(minuteHeight * maxOf(40, end - start)), verticalArrangement = Arrangement.Center) {
                                Text(timeLabel(start), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                Text("– ${timeLabel(end)}", style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
                                    color = colors.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                    layout.columns.forEach { day ->
                        Box(Modifier.weight(1f).fillMaxHeight()
                            .background(if (day.date == today) colors.primary.copy(alpha = 0.045f) else Color.Transparent)
                            .drawBehind {
                                drawLine(gridColor, Offset.Zero, Offset(0f, size.height), 1.dp.toPx())
                                separators.forEach { minute ->
                                    val y = (minuteHeight * (minute - firstMinute)).toPx()
                                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                                }
                            }.padding(horizontal = 2.dp)) {
                            day.blocks.forEach { block ->
                                WeeklyTile(block.activities,
                                    Modifier.offset(y = minuteHeight * (block.startMinute - firstMinute))
                                        .fillMaxWidth().height((minuteHeight * (block.endMinute - block.startMinute)).coerceAtLeast(52.dp))
                                        .padding(vertical = 2.dp), showClasses, swatches, active = indicator?.date == day.date &&
                                        block.activities.any { it.isRunningAt(indicator.minute) }) { selection = block.activities }
                            }
                            if (indicator?.date == day.date && indicator.minute >= firstMinute) {
                                Canvas(Modifier.fillMaxWidth().height(8.dp)
                                    .offset(y = minuteHeight * (indicator.minute - firstMinute) - 4.dp)
                                    .semantics { contentDescription = "Current time ${timeLabel(indicator.minute)}" }) {
                                    drawLine(indicatorColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 2.dp.toPx())
                                    drawCircle(indicatorColor, 3.dp.toPx(), Offset(3.dp.toPx(), size.height / 2f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    selection?.let { activities -> WeeklyActivityDetails(activities, showClasses) { selection = null } }
}

// The visual block may include extra space for touch targets. Only highlight actual activity time.
internal fun WeeklyActivity.isRunningAt(minute: Int): Boolean {
    val start = startMinute ?: return false
    val end = endMinute ?: return false
    return !cancelled() && minute in start until end
}

// Advance by the golden angle so successive subjects are far apart on the color wheel.
// Vary lightness too, so neighboring hues remain distinguishable in larger timetables.
internal fun subjectFill(slot: Int, dark: Boolean): Color {
    val hue = ((216.0 + slot * 137.507764) % 360.0).toFloat()
    val tone = (slot % 3 - 1) * 0.06f
    return if (dark) Color.hsl(hue, 0.78f, 0.73f + tone)
        else Color.hsl(hue, 0.65f, 0.45f + tone)
}

@Composable
private fun WeeklyTile(activities: List<WeeklyActivity>, modifier: Modifier, showClasses: Boolean, swatches: Map<String, Color>, active: Boolean = false, onClick: () -> Unit) {
    val single = activities.singleOrNull()
    val changed = activities.flatMap { (it.entry as? PersonalScheduleEntry.Lesson)?.cell?.lessons.orEmpty() }.mapNotNull { it.changeKind }
    val work = activities.flatMap { activity -> when (val entry = activity.entry) {
        is PersonalScheduleEntry.Lesson -> entry.cell.lessons.map { lessonWorkSummary(it.assessment, it.homework.orEmpty()) }
        is PersonalScheduleEntry.Event -> listOf(lessonWorkSummary(entry.event.evaluation, entry.event.homework.orEmpty()))
    } }.filter(String::isNotBlank).distinct().joinToString(" · ")
    val marker = when { LessonChangeKind.Assignment in changed -> "Z · "; changed.isNotEmpty() -> "S · "; else -> "" }
    val event = single?.entry is PersonalScheduleEntry.Event
    val colors = MaterialTheme.colorScheme
    val cancelled = activities.all { it.cancelled() }
    val subjects = activities.flatMap { (it.entry as? PersonalScheduleEntry.Lesson)?.cell?.lessons.orEmpty() }
        .mapNotNull { it.weeklySubjectKey() }.distinct().mapNotNull(swatches::get)
    val ticks = subjects.ifEmpty { listOf(if (event) colors.tertiary else colors.primary) }
    val ink = if (cancelled) colors.onSurfaceVariant else colors.onSurface
    val detailStyle = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp, letterSpacing = 0.sp)
    Surface(onClick = onClick, modifier = modifier.semantics {
        if (active) stateDescription = "In progress"
        contentDescription = activities.joinToString("; ") {
            "${it.date}: ${it.title()}, ${if (it.allDay) "all day" else it.startMinute?.let(::timeLabel) ?: "time unavailable"}${if (it.cancelled()) ", cancelled" else ""}"
        } + work.takeIf(String::isNotBlank)?.let { "; $it" }.orEmpty() + changed.distinct().joinToString(prefix = if (changed.isEmpty()) "" else "; ") { it.label }
    }, shape = RoundedCornerShape(5.dp), contentColor = ink,
        color = if (event) colors.tertiaryContainer else colors.surfaceContainerHigh,
        border = if (changed.isNotEmpty()) BorderStroke(1.dp, colors.tertiary) else null) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 1.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.width(if (active) 4.dp else 3.dp).height(28.dp).clip(CircleShape),
                verticalArrangement = Arrangement.spacedBy(1.dp)) {
                ticks.forEach { tick ->
                    Spacer(Modifier.fillMaxWidth().weight(1f).background(if (cancelled) tick.copy(alpha = 0.5f) else tick))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(marker + (single?.shortTitle() ?: "${activities.size} activities"), style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp),
                    color = ink, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Bold, maxLines = if (single == null) 2 else 1, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (cancelled) TextDecoration.LineThrough else TextDecoration.None)
                if (work.isNotBlank()) Text(work, style = detailStyle, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = colors.primary)
                single?.room()?.takeIf { it.isNotBlank() }?.let { room ->
                    Text(room, style = detailStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showClasses) single?.let { activity ->
                    (activity.entry as? PersonalScheduleEntry.Lesson)?.cell?.lessons.orEmpty().mapNotNull { it.sourceClassLabel }
                        .distinct().joinToString(" / ").takeIf(String::isNotBlank)?.let { classes ->
                            Text(classes, style = detailStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeeklyActivityDetails(activities: List<WeeklyActivity>, showClasses: Boolean, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Text(if (activities.size > 1) "Activities" else "Activity details", style = MaterialTheme.typography.titleLarge) }
            activities.forEach { activity ->
                item(key = activity.key) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(activity.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), style = MaterialTheme.typography.labelLarge)
                        when (val entry = activity.entry) {
                            is PersonalScheduleEntry.Lesson -> {
                                Text("Period ${entry.cell.periodNumber} · ${entry.cell.periodTimeLabel()}",
                                    style = MaterialTheme.typography.bodyMedium)
                                entry.cell.lessons.forEachIndexed { index, lesson ->
                                    if (index > 0) HorizontalDivider()
                                    Text(lesson.subjectTitle ?: lesson.subjectCode ?: "Lesson", style = MaterialTheme.typography.titleMedium)
                                    lesson.changeKind?.let { kind ->
                                        Text(kind.label, color = MaterialTheme.colorScheme.tertiary)
                                        Text(lesson.change?.originalSubject?.let { "Originally scheduled: $it" } ?: "Original lesson details are not provided.",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    (lesson.teacherFullName ?: lesson.teacher)?.takeIf(String::isNotBlank)?.let { Text("Teacher: $it") }
                                    lesson.room?.takeIf(String::isNotBlank)?.let { Text("Room: $it") }
                                    if (showClasses) lesson.sourceClassLabel?.takeIf(String::isNotBlank)?.let { Text("Class: $it") }
                                    lesson.groupLabel?.takeIf(String::isNotBlank)?.let { Text(it) }
                                    (lesson.notes + listOfNotNull(lesson.change?.description)).filter(String::isNotBlank).distinct().forEach { Text(it) }
                                    if (lesson.isCancelled) Text("Cancelled", color = MaterialTheme.colorScheme.error)
                                    LessonWorkDetails(lesson.assessment, lesson.homework.orEmpty())
                                }
                            }
                            is PersonalScheduleEntry.Event -> {
                                val event = entry.event
                                Text(activity.title(), style = MaterialTheme.typography.titleMedium)
                                Text(if (activity.allDay) "All day" else if (activity.startMinute == null) "Time unavailable" else "${event.from} – ${event.to}")
                                event.classroom?.takeIf(String::isNotBlank)?.let { Text("Room: $it") }
                                event.teachers.orEmpty().takeIf { it.isNotEmpty() }?.let { Text("Teacher: ${it.joinToString(", ")}") }
                                event.description?.takeIf(String::isNotBlank)?.let { Text(remember(it) { Jsoup.parseBodyFragment(it).text() }) }
                                event.notes.orEmpty().mapNotNull { note ->
                                    if (note.isJsonPrimitive && note.asJsonPrimitive.isString) note.asString else null
                                }.distinct().forEach { Text(it) }
                                if (event.isCancelled) Text("Cancelled", color = MaterialTheme.colorScheme.error)
                                LessonWorkDetails(event.evaluation, event.homework.orEmpty())
                            }
                        }
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberSchoolClock(): ZonedDateTime {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(ZonedDateTime.now(SCHOOL_ZONE), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val now = ZonedDateTime.now(SCHOOL_ZONE)
                value = now
                delay(60_000L - now.second * 1_000L - now.nano / 1_000_000L)
            }
        }
    }.value
}
