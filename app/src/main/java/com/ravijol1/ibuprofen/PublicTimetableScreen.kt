package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.unit.dp
import com.ravijol1.ibuprofen.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter

private enum class ScheduleView(val label: String, val plural: String) {
    Class("Class", "classes"), Teacher("Teacher", "teachers"), Room("Room", "rooms")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PublicTimetableScreen(
    meta: SchoolMeta?,
    schoolLoading: Boolean,
    schoolError: String?,
    onReloadSchool: () -> Unit,
    settings: SettingsStore,
    modifier: Modifier = Modifier,
    foregroundRevision: Int = 0
) {
    val repository = NetworkProvider.repository
    var mode by rememberSaveable { mutableStateOf(ScheduleView.Class) }
    var classId by rememberSaveable { mutableStateOf(settings.selectedPublicClassId) }
    var teacher by rememberSaveable { mutableStateOf<String?>(null) }
    var room by rememberSaveable { mutableStateOf<String?>(null) }
    var weekId by rememberSaveable(meta?.schoolKey, meta?.currentWeekId) { mutableIntStateOf(meta?.currentWeekId ?: 0) }
    var weekView by rememberSaveable(meta?.schoolKey) { mutableStateOf(meta?.schoolKey?.let(settings::publicWeekView) == true) }
    fun chooseView(weekly: Boolean) {
        weekView = weekly
        meta?.schoolKey?.let { settings.setPublicWeekView(it, weekly) }
    }
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    val now = rememberSchoolClock()
    val today = now.toLocalDate()
    var pickerMode by remember { mutableStateOf(mode) }
    var showPicker by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var refreshVersion by remember { mutableIntStateOf(0) }
    val offline = LocalOffline.current
    var saved by remember(mode, classId, teacher, room, weekId) { mutableLongStateOf(0L) }
    var handled by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var failedClasses by remember { mutableStateOf<List<ClassInfo>>(emptyList()) }
    var displayedWeek by remember(meta?.schoolKey, mode, classId, teacher, room, weekId) { mutableStateOf<TimetableWeek?>(null) }
    var directory by remember(meta?.schoolKey) { mutableStateOf<PublicDirectory?>(null) }
    val entity = when (mode) {
        ScheduleView.Class -> meta?.classes?.firstOrNull { it.id == classId }?.label
        ScheduleView.Teacher -> teacher
        ScheduleView.Room -> room
    }
    val options = remember(pickerMode, meta, directory) { when (pickerMode) {
        ScheduleView.Class -> meta?.classes.orEmpty().map { it.label }
        ScheduleView.Teacher -> directory?.teachers.orEmpty()
        ScheduleView.Room -> directory?.rooms.orEmpty()
    } }
    fun refresh() {
        // Refresh network data without removing the last successful disk/UI snapshot.
        repository.clearAllCaches()
        refreshVersion++
        onReloadSchool()
    }

    LaunchedEffect(meta?.classes) {
        if (meta != null && meta.classes.none { it.id == classId }) classId = null
    }

    fun showWeek(week: TimetableWeek?) {
        displayedWeek = week
        week?.let {
            if (selectedDay == null || it.days.none { day -> day.date.toString() == selectedDay }) {
                val today = LocalDate.now(SCHOOL_ZONE)
                selectedDay = (it.days.firstOrNull { day -> day.date == today && day.date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
                    ?: it.days.firstOrNull { day -> day.date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
                    ?: it.days.firstOrNull())?.date?.toString()
            }
        }
    }
    // Obsolete selections are cancelled; refreshing the same selection keeps its content visible.
    LaunchedEffect(meta?.schoolKey, mode, classId, teacher, room, weekId, refreshVersion, foregroundRevision) {
        failure = null
        failedClasses = emptyList()
        progress = null
        loading = false
        val school = meta ?: return@LaunchedEffect
        val requestedWeek = if (weekId == 0) school.currentWeekId ?: 0 else weekId
        if (directory == null) directory = repository.cachedDirectory(school.schoolKey)
        if (entity == null) return@LaunchedEffect
        if (displayedWeek == null) {
            showWeek(when (mode) {
                ScheduleView.Class -> repository.cachedTimetableWeek(school.schoolKey, classId!!, requestedWeek)
                ScheduleView.Teacher -> teacher?.let { repository.cachedEntityWeek(school.schoolKey, "teacher", it, requestedWeek) }
                ScheduleView.Room -> room?.let { repository.cachedEntityWeek(school.schoolKey, "room", it, requestedWeek) }
            })
        }
        val manual = refreshVersion != handled
        handled = refreshVersion
        val suffix = when (mode) {
            ScheduleView.Class -> "class:$classId:$requestedWeek"
            ScheduleView.Teacher -> teacher?.let { "teacher:$it:$requestedWeek" }
            ScheduleView.Room -> room?.let { "room:$it:$requestedWeek" }
        }
        val cacheId = suffix ?: "directory"
        saved = repository.savedAt(school.schoolKey, cacheId)
        if (!manual) {
            if (displayedWeek != null && CachePolicy.fresh(saved, CachePolicy.PUBLIC)) return@LaunchedEffect
        }
        loading = true
        try {
            when (mode) {
                ScheduleView.Class -> showWeek(repository.loadTimetableWeek(school.schoolKey, classId!!, requestedWeek, refresh = true))
                else -> {
                    val (choices, result) = repository.publicDirectory(school, requestedWeek) { done, total -> progress = done to total }
                    directory = choices
                    failedClasses = result.failedClasses
                    val selected = if (mode == ScheduleView.Teacher) teacher else room
                    if (selected != null) {
                        val kind = if (mode == ScheduleView.Teacher) "teacher" else "room"
                        val fresh = withContext(Dispatchers.Default) {
                            if (mode == ScheduleView.Teacher) TimetableAggregation.forTeacher(result.weeks, selected)
                            else TimetableAggregation.forRoom(result.weeks, selected)
                        }
                        // A partial scan must not replace a previously complete teacher/room timetable.
                        if (result.failedClasses.isEmpty() && fresh != null) {
                            repository.saveEntityWeek(school.schoolKey, kind, selected, requestedWeek, fresh)
                            showWeek(fresh)
                        } else if (displayedWeek == null) showWeek(fresh)
                    }
                }
            }
            saved = repository.savedAt(school.schoolKey, cacheId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "Could not load the timetable."
        } finally {
            loading = false
        }
    }

    val weeks = meta?.allWeekIds.orEmpty().ifEmpty { (1..52).toList() }.sorted()
    val currentWeek = meta?.currentWeekId ?: 0
    val shownId = if (weekId == 0) currentWeek else weekId
    val previousWeek = weeks.lastOrNull { it < shownId }
    val nextWeek = weeks.firstOrNull { it > shownId }
    val week = displayedWeek
    val shortDate = DateTimeFormatter.ofPattern("d MMM")
    val dayFormat = DateTimeFormatter.ofPattern("EEE")
    val message = failure ?: schoolError
    val shownDays = week?.days.orEmpty().filter { it.date.toString() == selectedDay }
    val weekdays = week?.days.orEmpty().filter { it.date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }

    BoxWithConstraints(modifier.fillMaxSize()) {
    val headerLimit = minOf(maxHeight * 0.5f, maxOf(56.dp, maxHeight - 180.dp))
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().heightIn(max = headerLimit).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenTitle("Timetable", meta?.schoolName ?: "eAsistent", { refresh() }, loading || schoolLoading) {
            if (week != null) SyncIcon(saved, offline, message != null)
        }
        OutlinedCard(onClick = { pickerMode = mode; query = ""; showPicker = true }, modifier = Modifier.fillMaxWidth(), enabled = meta != null) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(entity?.let { "${mode.label} · $it" } ?: "Choose a ${mode.label.lowercase()}", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE), maxLines = 1)
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_expand_more), "Choose timetable")
            }
        }
        WeekBar(week?.let { anchor -> weeks.associate { id -> anchor.weekStart.plusWeeks((id - shownId).toLong()) to id } }.orEmpty(),
            week?.weekStart, week?.let { "${it.weekStart.format(shortDate)} – ${it.weekEnd.format(shortDate)}" }
                ?: if (weekId == 0) "Current week" else "Week $weekId",
            previousWeek, nextWeek, { weekId = it },
            if (shownId != currentWeek || (!weekView && weekdays.any { it.date == today } && selectedDay != today.toString())) ({
                weekId = currentWeek; selectedDay = today.toString(); chooseView(false)
            }) else null)
        if ((loading || schoolLoading) && week == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress?.let { "Loading school timetables · ${it.first}/${it.second}" } ?: "Loading timetable…",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (message != null && week == null) ErrorNotice(message) { refresh() }
        if (failedClasses.isNotEmpty() && failure == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Incomplete: ${failedClasses.size} classes unavailable", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { refresh() }) { Text("Retry") }
            }
        }
        }
        if (week != null) {
            LazyRow(Modifier.fillMaxWidth().nestedScroll(DayStripScrollConnection), horizontalArrangement = DayStripArrangement) {
                item { FilterChip(weekView, { chooseView(true) }, label = { Text("Week") }) }
                items(weekdays, key = { it.date.toString() }) { day ->
                    FilterChip(!weekView && day.date.toString() == selectedDay,
                        { selectedDay = day.date.toString(); chooseView(false) }, label = { Text(day.date.format(dayFormat)) })
                }
            }
            if (weekView) key(meta?.schoolKey, mode, entity, week.weekStart) {
                val content = remember(week) { PersonalSchedule(week, emptyList()) }
                WeeklyScheduleGrid(content, Modifier.weight(1f), showClasses = mode != ScheduleView.Class) { date ->
                    selectedDay = date.toString(); chooseView(false)
                }
            } else LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 20.dp)) {
                shownDays.forEach { day ->
                    item { Text(day.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    val cells = day.lessonsByPeriod.filterIsInstance<PeriodCell.WithLessons>()
                    if (cells.isEmpty()) item { ScheduleEmptyState("No lessons scheduled", "Try another day or week.") }
                    items(cells) { cell -> LessonPeriodCard(cell, day.date, now, showClasses = mode != ScheduleView.Class) }
                }
            }
        } else if (!loading && !schoolLoading && message == null) {
            ScheduleEmptyState("Choose a ${mode.label.lowercase()}", when (mode) {
                ScheduleView.Class -> "View the lessons for your class."
                ScheduleView.Teacher -> "See which classes a teacher has and where."
                ScheduleView.Room -> "See which classes are using a room."
            })
        }
    }

    }

    if (showPicker) {
        var scanning by remember { mutableStateOf(false) }
        var scanError by remember { mutableStateOf(false) }
        var scanProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        LaunchedEffect(pickerMode != ScheduleView.Class, meta, shownId, foregroundRevision) {
            val school = meta ?: return@LaunchedEffect
            if (pickerMode == ScheduleView.Class) return@LaunchedEffect
            if (directory != null && CachePolicy.fresh(repository.savedAt(school.schoolKey, "directory"), CachePolicy.DIRECTORY)) return@LaunchedEffect
            scanning = true
            scanError = false
            try {
                directory = repository.publicDirectory(school, shownId) { done, total -> scanProgress = done to total }.first
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { scanError = true }
            finally { scanning = false }
        }
        ModalBottomSheet(onDismissRequest = { showPicker = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                ScheduleView.entries.forEachIndexed { index, view ->
                    SegmentedButton(selected = pickerMode == view, onClick = {
                        if (pickerMode != view) { pickerMode = view; query = "" }
                    }, shape = SegmentedButtonDefaults.itemShape(index, ScheduleView.entries.size), label = { Text(view.label) })
                }
            }
            OutlinedTextField(query, onValueChange = { query = it }, label = { Text("Search ${pickerMode.plural}") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp))
            if (scanning && options.isEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
                Text(scanProgress?.let { "Loading ${it.first}/${it.second} classes…" } ?: "Loading choices…", Modifier.padding(24.dp))
            }
            val filtered = options.filter { it.contains(query.trim(), ignoreCase = true) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(filtered, key = { it }) { option ->
                    TextButton(onClick = {
                        mode = pickerMode
                        when (pickerMode) {
                            ScheduleView.Class -> {
                                classId = meta?.classes?.firstOrNull { it.label == option }?.id
                                settings.selectedPublicClassId = classId
                            }
                            ScheduleView.Teacher -> teacher = option
                            ScheduleView.Room -> room = option
                        }
                        showPicker = false
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(option, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (filtered.isEmpty() && !scanning) item {
                    Text(if (scanError) "Could not load choices. Close this sheet and try again."
                        else if (query.isNotBlank()) "No matches" else "No ${pickerMode.plural} found for this week.", Modifier.padding(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ScheduleEmptyState(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
