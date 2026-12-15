package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
        selectedDay = selectedSchoolDay(loaded.week.days, selectedDay, LocalDate.now(SCHOOL_ZONE))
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
        loadingWeeks = manual || weeks.isEmpty()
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
        loadingEvents = manual || schedule == null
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
        ScreenTitle("Schedule", child?.displayName?.takeIf { profileUi.profiles.size > 1 }, onRefresh = { if (child == null) profileUi.onRetry() else revision++ }, loading = loading,
            refreshing = (loadingEvents || loadingWeeks) && schedule != null) {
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
                if (current != null && (current.from != start || (weekdays.any { it.date == today } && (weekView || selectedDay != today.toString())))) ({
                    start = current.from; selectedDay = today.toString(); chooseView(false)
                }) else null)
            if (loading && schedule == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (schedule == null) error?.let { message -> ErrorNotice(message) { revision++ } }
            if (personal != null) {
                if (!weekView) DayStrip(weekdays, selectedDay) { date ->
                    if (date != null) selectedDay = date.toString()
                    chooseView(date == null)
                }
                if (weekView) key(child.uuid, personal.week.weekStart) {
                    WeeklyScheduleGrid(personal, Modifier.weight(1f), currentTime = now, settings = settings) { date -> selectedDay = date.toString(); chooseView(false) }
                } else {
                    val day = personal.week.days.firstOrNull { it.date.toString() == selectedDay }
                    if (day != null) key(child.uuid, day.date) {
                        val original = schedule?.week?.days?.firstOrNull { it.date == day.date }
                        DayAgenda(day, now, Modifier.weight(1f), events = personal.events, original = original) { showGroups = true }
                    }
                }
            }
        }
    }
}
