package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.ravijol1.ibuprofen.data.*
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter

@Composable
internal fun PersonalTimetableScreen(auth: AuthRepository, profileUi: ProfileUi, jumpDate: String?, settings: SettingsStore, onSessionExpired: () -> Unit, foregroundRevision: Int = 0) {
    val child = profileUi.selected
    val context = LocalContext.current.applicationContext
    var groups by remember(child?.uuid, child?.schoolYear) { mutableStateOf(child?.let { settings.personalGroups(it.uuid, it.schoolYear) } ?: PersonalGroups()) }
    var showGroups by remember(child?.uuid) { mutableStateOf(false) }
    var jumpConsumed by rememberSaveable(jumpDate) { mutableStateOf(false) }
    var weekView by rememberSaveable(child?.uuid) {
        mutableStateOf((jumpDate == null || jumpConsumed) && child?.uuid?.let(settings::scheduleWeekView) == true)
    }
    fun chooseView(weekly: Boolean) {
        weekView = weekly
        child?.uuid?.let { settings.setScheduleWeekView(it, weekly) }
    }
    var weeks by remember(child?.uuid) { mutableStateOf<List<MobileSchoolWeek>>(emptyList()) }
    var start by rememberSaveable(child?.uuid) { mutableStateOf<String?>(null) }
    var selectedDay by rememberSaveable(child?.uuid) { mutableStateOf(jumpDate) }
    var revision by remember { mutableIntStateOf(0) }
    val offline = LocalOffline.current
    var saved by remember(child?.uuid, start) { mutableLongStateOf(0L) }
    var handledWeeks by remember { mutableIntStateOf(0) }
    var handledEvents by remember { mutableIntStateOf(0) }
    var loadingWeeks by remember { mutableStateOf(false) }
    var loadingEvents by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var schedule by remember(child?.uuid, start) { mutableStateOf<PersonalSchedule?>(null) }
    val selectedWeek = weeks.firstOrNull { it.from == start }
    val loading = loadingWeeks || loadingEvents || profileUi.loading
    fun showWeeks(loaded: List<MobileSchoolWeek>) {
        val today = LocalDate.now(SCHOOL_ZONE)
        weeks = schoolWeeksAtDate(loaded, today)
        val jump = runCatching { jumpDate?.takeUnless { jumpConsumed }?.let(LocalDate::parse) }.getOrNull()
        if (jump != null) { weekView = false; selectedDay = jump.toString() }
        if (jump != null || start == null || weeks.none { it.from == start }) {
            start = (weeks.firstOrNull { jump != null && jump in LocalDate.parse(it.from)..LocalDate.parse(it.to) }
                ?: weeks.firstOrNull { it.current } ?: weeks.firstOrNull())?.from
        }
        if (jump != null) jumpConsumed = true
    }
    fun showSchedule(loaded: PersonalSchedule) {
        schedule = loaded
        val days = loaded.week.days
        if (selectedDay == null || days.none { it.date.toString() == selectedDay }) {
            selectedDay = (days.firstOrNull { it.date == LocalDate.now(SCHOOL_ZONE) && it.date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
                ?: days.firstOrNull { it.date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) } ?: days.firstOrNull())?.date?.toString()
        }
    }
    LaunchedEffect(child?.uuid, revision, jumpDate, foregroundRevision) {
        error = null
        val student = child ?: return@LaunchedEffect
        if (weeks.isEmpty()) auth.cachedSchoolWeeks(student.uuid)?.let(::showWeeks)
        val manual = revision != handledWeeks
        handledWeeks = revision
        if (!manual && weeks.isNotEmpty() && CachePolicy.fresh(auth.savedAt("weeks:${student.uuid}"), CachePolicy.DIRECTORY)) {
            showWeeks(weeks)
            return@LaunchedEffect
        }
        loadingWeeks = weeks.isEmpty()
        try {
            showWeeks(auth.getSchoolWeeks(student.uuid))
            if (weeks.isEmpty()) error = "No school weeks were returned for this student."
        } catch (e: CancellationException) { throw e
        } catch (e: SessionExpiredException) { onSessionExpired()
        } catch (e: Exception) { error = e.message
        } finally { loadingWeeks = false }
    }
    LaunchedEffect(child?.uuid, selectedWeek?.from, selectedWeek?.to, revision, foregroundRevision) {
        val student = child ?: return@LaunchedEffect
        val week = selectedWeek ?: return@LaunchedEffect
        val from = LocalDate.parse(week.from)
        val to = LocalDate.parse(week.to)
        if (schedule == null) auth.cachedPersonalSchedule(student, from, to)?.let(::showSchedule)
        val manual = revision != handledEvents
        handledEvents = revision
        val key = "events:${student.uuid}:$from:$to"
        saved = auth.savedAt(key)
        error = null
        if (!manual && schedule != null && CachePolicy.fresh(saved, CachePolicy.PERSONAL)) return@LaunchedEffect
        loadingEvents = schedule == null
        try {
            showSchedule(auth.getPersonalSchedule(student, from, to))
            saved = auth.savedAt(key)
        } catch (e: CancellationException) { throw e
        } catch (e: SessionExpiredException) { onSessionExpired()
        } catch (e: Exception) { error = e.message
        } finally { loadingEvents = false }
    }
    val index = weeks.indexOf(selectedWeek)
    val current = weeks.firstOrNull { it.current }
    val shortDate = DateTimeFormatter.ofPattern("d MMM")
    LaunchedEffect(schedule, child?.uuid) {
        val loaded = schedule ?: return@LaunchedEffect
        val student = child ?: return@LaunchedEffect
        val discovered = discoverPersonalGroups(loaded, groups)
        if (discovered != groups) { groups = discovered; settings.setPersonalGroups(student.uuid, student.schoolYear, discovered) }
    }
    val personal = remember(schedule, groups) { schedule?.let { filterPersonalGroups(it, groups) } }
    val weekGroups = remember(schedule) { schedule?.let(::discoverTimetableEntries).orEmpty() }
    if (showGroups) PersonalGroupsSheet(groups, schedule?.week?.weekStart, weekGroups, onSave = { updated ->
        groups = updated
        child?.let { settings.setPersonalGroups(it.uuid, it.schoolYear, updated) }
        if (settings.remindersEnabled && settings.selectedChildUuid == child?.uuid) {
            ReminderAlarms.restore(context)
            ReminderWorker.refresh(context)
        }
    }, onDismiss = { showGroups = false })
    val weekdays = personal?.week?.days.orEmpty().filter { it.date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
    val now = rememberSchoolClock()
    val today = now.toLocalDate()
    val weekKey = selectedWeek?.from?.let { groupWeekKey(LocalDate.parse(it)) }
    val filtered = groups.entryChoices.orEmpty().keys.any { it.endsWith("@$weekKey") } ||
        groups.choices.any { (key, choice) -> choice.hidden || (choice.variant != null && ('@' !in key || key.endsWith("@$weekKey"))) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenTitle("Schedule", onRefresh = { if (child == null) profileUi.onRetry() else revision++ }, loading = loading) {
            if (schedule != null) SyncIcon(saved, offline, error != null)
            if (child != null) IconButton(onClick = { showGroups = true }, enabled = schedule != null) {
                BadgedBox(badge = { if (filtered) Badge() }) {
                    Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_filter), if (filtered) "Groups, filters active" else "Groups")
                }
            }
        }
        if (child == null) StudentSelector(profileUi)
        else {
            WeekBar(weeks.associate { LocalDate.parse(it.from) to it.from }, start?.let(LocalDate::parse),
                selectedWeek?.let { "${LocalDate.parse(it.from).format(shortDate)} – ${LocalDate.parse(it.to).format(shortDate)}" } ?: "School week",
                weeks.getOrNull(index - 1)?.from, weeks.getOrNull(index + 1)?.from, { start = it },
                if (current != null && (current.from != start || (!weekView && weekdays.any { it.date == today } && selectedDay != today.toString()))) ({
                    start = current.from; selectedDay = today.toString(); chooseView(false)
                }) else null)
            if (loading && schedule == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (schedule == null) error?.let { message -> ErrorNotice(message) { revision++ } }
            if (personal != null) {
                LazyRow(Modifier.fillMaxWidth().nestedScroll(DayStripScrollConnection), horizontalArrangement = DayStripArrangement) {
                    item { FilterChip(weekView, { chooseView(true) }, label = { Text("Week") }) }
                    items(weekdays, key = { it.date.toString() }) { day ->
                        FilterChip(!weekView && selectedDay == day.date.toString(), { selectedDay = day.date.toString(); chooseView(false) },
                            label = { Text(day.date.format(DateTimeFormatter.ofPattern("EEE"))) })
                    }
                }
                if (weekView) key(child.uuid, personal.week.weekStart) {
                    WeeklyScheduleGrid(personal, Modifier.weight(1f)) { date -> selectedDay = date.toString(); chooseView(false) }
                } else LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    personal.week.days.filter { it.date.toString() == selectedDay }.forEach { day ->
                        item { Text(day.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        val timeline = personalScheduleTimeline(day, personal.events)
                        items(timeline, key = { entry -> when (entry) {
                            is PersonalScheduleEntry.Event -> "${day.date}:event:${entry.event.slug}"
                            is PersonalScheduleEntry.Lesson -> "${day.date}:lesson:${entry.cell.periodNumber}:${entry.startTime}:${entry.cell.timeRange.endInclusive}"
                        } }) { entry -> when (entry) {
                            is PersonalScheduleEntry.Lesson -> LessonPeriodCard(entry.cell, day.date, now)
                            is PersonalScheduleEntry.Event -> PersonalEventCard(entry.event)
                        } }
                        if (timeline.isEmpty()) item { EmptyNotice("No lessons shown", if (groups.entryChoices.orEmpty().isNotEmpty() || groups.choices.values.any { it.hidden || it.variant != null }) "Check your group choices or choose another day." else "Try another day or week.") }
                    }
                }
            }
        }
    }
}



@Composable
private fun PersonalEventCard(event: MobileEvent) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(event.title ?: event.shortTitle ?: "School event", style = MaterialTheme.typography.titleMedium)
            Text(if (event.isAllDay) "All day" else "${event.from} – ${event.to}", style = MaterialTheme.typography.bodySmall)
            event.classroom?.takeIf { it.isNotBlank() }?.let { Text("Room $it", style = MaterialTheme.typography.bodyMedium) }
            event.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (event.isCancelled) Text("Cancelled", color = MaterialTheme.colorScheme.error)
            LessonWorkDetails(event.evaluation, event.homework.orEmpty())
        }
    }
}
