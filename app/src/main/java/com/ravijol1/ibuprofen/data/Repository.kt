package com.ravijol1.ibuprofen.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

class TimetableRepository(private val api: EAsistentApi, private val cache: PublicTimetableCache? = null,
    private val today: () -> java.time.LocalDate = { java.time.LocalDate.now(SCHOOL_ZONE) }) {
    private var source = "direct"
    private val aggregateMutex = kotlinx.coroutines.sync.Mutex()
    private val aggregates = ConcurrentHashMap<String, Pair<Long, SchoolTimetables>>()
    private fun cacheKey(school: String, suffix: String, sourceId: String = source): String {
        val date = today()
        val year = if (date.monthValue >= 9) date.year else date.year - 1
        return "v1:$sourceId:$school:$year:$suffix"
    }

    internal suspend fun savedAt(school: String, suffix: String) = withContext(Dispatchers.IO) {
        cache?.saved(cacheKey(school, suffix)) ?: 0L
    }
    internal fun diskBytes() = cache?.bytes() ?: 0L
    internal fun clearSaved() { clearAllCaches(); cache?.clear() }

    suspend fun cachedSchoolMeta(schoolKey: String): SchoolMeta? = withContext(Dispatchers.IO) {
        runCatching {
            val saved = cache?.read(cacheKey(schoolKey, "meta"), CachedSchoolMeta::class.java) ?: return@runCatching null
            val monday = java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)
            val elapsed = java.time.temporal.ChronoUnit.WEEKS.between(java.time.LocalDate.parse(saved.savedOn).with(monday), today().with(monday))
            val current = saved.meta.currentWeekId?.plus(elapsed.toInt())
                ?.takeIf { it in saved.meta.allWeekIds.orEmpty().ifEmpty { (1..52).toList() } }
            saved.meta.copy(currentWeekId = current, currentWeekLabel = saved.meta.currentWeekLabel.takeIf { elapsed == 0L })
        }.getOrNull()
    }

    suspend fun cachedTimetableWeek(schoolKey: String, classId: Int, weekId: Int): TimetableWeek? =
        cachedWeek(schoolKey, "class:$classId:$weekId")

    internal suspend fun cachedDirectory(schoolKey: String): PublicDirectory? = withContext(Dispatchers.IO) {
        cache?.read(cacheKey(schoolKey, "directory"), PublicDirectory::class.java)
    }

    internal suspend fun cachedEntityWeek(schoolKey: String, kind: String, name: String, weekId: Int): TimetableWeek? =
        cachedWeek(schoolKey, "$kind:$name:$weekId")

    private suspend fun cachedWeek(schoolKey: String, key: String): TimetableWeek? = withContext(Dispatchers.IO) {
        runCatching { cache?.read(cacheKey(schoolKey, key), CachedPublicWeek::class.java)?.toDomain() }.getOrNull()
    }

    private suspend fun saveWeek(key: String, week: TimetableWeek) = withContext(Dispatchers.IO) {
        cache?.write(key, CachedPublicWeek.from(week))
    }

    internal suspend fun publicDirectory(school: SchoolMeta, weekId: Int,
        onProgress: (Int, Int) -> Unit = { _, _ -> }): Pair<PublicDirectory, SchoolTimetables> {
        val key = cacheKey(school.schoolKey, "aggregate:$weekId")
        val directoryKey = cacheKey(school.schoolKey, "directory")
        aggregateMutex.lock()
        try {
            aggregates.entries.removeIf { System.nanoTime() - it.value.first >= 60_000_000_000L }
            val recent = aggregates[key]?.takeIf { System.nanoTime() - it.first < 60_000_000_000L }?.second
            val result = recent ?: loadSchoolTimetables(school.schoolKey, school.classes, weekId, refresh = true,
                onProgress = onProgress).also { if (it.failedClasses.isEmpty()) aggregates[key] = System.nanoTime() to it }
            check(result.weeks.isNotEmpty()) { "Could not refresh the school timetables." }
            val old = cachedDirectory(school.schoolKey)
            val directory = withContext(Dispatchers.Default) {
                PublicDirectory((TimetableAggregation.teachers(result.weeks) + old?.teachers.orEmpty()).distinct().sorted(),
                    (TimetableAggregation.rooms(result.weeks) + old?.rooms.orEmpty()).distinct().sorted())
            }
            if (result.failedClasses.isEmpty() || old == null) withContext(Dispatchers.IO) { cache?.write(directoryKey, directory) }
            return directory to result
        } finally { aggregateMutex.unlock() }
    }

    internal suspend fun saveEntityWeek(schoolKey: String, kind: String, name: String, weekId: Int, week: TimetableWeek) =
        saveWeek(cacheKey(schoolKey, "$kind:$name:$weekId"), week)

    private var proxyApi: IbuprofenProxyApi? = null

    companion object {
        const val DEFAULT_SCHOOL_KEY = "5738623c4f3588f82583378c44ceb026102d6bae"
    }

    fun setProxy(api: IbuprofenProxyApi?, server: String = "proxy") {
        val next = if (api == null) "direct" else server.trim().trimEnd('/')
        if (next != source) clearAllCaches()
        source = next
        this.proxyApi = api
    }

    // Namespace includes the school year and selected public source.
    private val weekCache = ConcurrentHashMap<String, TimetableWeek>()
    fun clearAllCaches() {
        weekCache.clear()
        aggregates.clear()
    }

    suspend fun loadSchoolMeta(schoolKey: String, useProxy: Boolean = true): SchoolMeta {
        val metadataKey = cacheKey(schoolKey, "meta")
        println("[DEBUG_LOG] TimetableRepository.loadSchoolMeta: schoolKey=$schoolKey, proxyApi=$proxyApi")
        proxyApi?.takeIf { useProxy }?.let { proxy ->
            try {
                val res = proxy.getSchoolMeta(schoolKey)
                println("[DEBUG_LOG] TimetableRepository.loadSchoolMeta: proxy response code=${res.code()}")
                if (res.isSuccessful) {
                    return (res.body()?.data ?: error("Empty school meta from proxy")).also {
                        withContext(Dispatchers.IO) { cache?.write(metadataKey, CachedSchoolMeta(it, today().toString())) }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                println("[DEBUG_LOG] TimetableRepository.loadSchoolMeta: proxy error=${e.message}")
            }
        }
        val res = api.getSchoolPage(schoolKey)
        val body = res.body() ?: error("Empty school page")
        if (!res.isSuccessful) error("School page: HTTP ${res.code()}")
        return withContext(Dispatchers.Default) { SchoolPageParser.parse(body, schoolKey) }.also {
            withContext(Dispatchers.IO) { cache?.write(metadataKey, CachedSchoolMeta(it, today().toString())) }
        }
    }

    suspend fun loadTimetableWeek(schoolKey: String, classId: Int, weekId: Int, useProxy: Boolean = true, refresh: Boolean = false, persist: Boolean = true): TimetableWeek {
        require(weekId in 0..52) { "weekId out of range" }
        val key = cacheKey(schoolKey, "class:$classId:$weekId")
        if (!refresh) weekCache[key]?.let { return it }

        println("[DEBUG_LOG] TimetableRepository.loadTimetableWeek: key=$key, proxyApi=$proxyApi")
        proxyApi?.takeIf { useProxy }?.let { proxy ->
            try {
                val res = proxy.getClassTimetable(schoolKey, classId, weekId)
                println("[DEBUG_LOG] TimetableRepository.loadTimetableWeek: proxy response code=${res.code()}")
                if (res.isSuccessful) {
                    val body = res.body()?.data ?: error("Empty timetable from proxy")
                    val parsed = withContext(Dispatchers.Default) { body.toDomain(classId) }
                    if (persist) { if (weekCache.size >= 24) weekCache.clear(); weekCache[key] = parsed }
                    if (persist) saveWeek(key, parsed)
                    return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                println("[DEBUG_LOG] TimetableRepository.loadTimetableWeek: proxy error=${e.message}")
            }
        }

        val res = api.getTimetable(schoolKey, classId, weekId = weekId)
        if (!res.isSuccessful) error("Timetable: HTTP ${res.code()}")
        val body = res.body() ?: error("Empty timetable body")
        val parsed = withContext(Dispatchers.Default) { TimetableParser.parse(classId, body) }
        if (persist) { if (weekCache.size >= 24) weekCache.clear(); weekCache[key] = parsed }
        if (persist) saveWeek(key, parsed)
        return parsed
    }

    // Aggregate directly from the public source while the proxy is being updated.
    suspend fun loadSchoolTimetables(
        schoolKey: String,
        classes: List<ClassInfo>,
        weekId: Int,
        refresh: Boolean = false,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): SchoolTimetables = coroutineScope {
        val ready = mutableMapOf<Int, TimetableWeek>()
        proxyApi?.let { proxy ->
            try {
                val response = proxy.getSchoolTimetables(schoolKey, weekId)
                if (response.isSuccessful) response.body()?.let { envelope ->
                    val missing = envelope.meta?.missing_class_ids.orEmpty().toSet()
                    withContext(Dispatchers.Default) {
                    envelope.data.filter { it.classId !in missing }.forEach { cached ->
                        val cls = classes.firstOrNull { it.id == cached.classId } ?: return@forEach
                        val week = cached.toDomain(cls.id)
                        ready[cls.id] = annotateWeekWithClassLabel(week, cls.label)
                    }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        val sem = Semaphore(4)
        val completed = java.util.concurrent.atomic.AtomicInteger()
        val results = classes.map { cls ->
            async {
                val week = try {
                    sem.withPermit {
                        ready[cls.id] ?: annotateWeekWithClassLabel(loadTimetableWeek(schoolKey, cls.id, weekId, refresh = refresh, persist = false), cls.label)
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    null
                }
                onProgress(completed.incrementAndGet(), classes.size)
                cls to week
            }
        }.awaitAll()
        SchoolTimetables(results.mapNotNull { it.second }, results.filter { it.second == null }.map { it.first })
    }

    suspend fun loadAllTimetablesForWeek(schoolKey: String, classes: List<ClassInfo>, weekId: Int): List<TimetableWeek> =
        loadSchoolTimetables(schoolKey, classes, weekId).weeks

    private fun annotateWeekWithClassLabel(week: TimetableWeek, classLabel: String): TimetableWeek {
        val newDays = week.days.map { day ->
            val newCells = day.lessonsByPeriod.map { cell ->
                when (cell) {
                    is PeriodCell.Empty -> cell
                    is PeriodCell.WithLessons -> cell.copy(
                        lessons = cell.lessons.map { les ->
                            if (les.sourceClassLabel == null) les.copy(sourceClassLabel = classLabel) else les
                        }
                    )
                }
            }
            day.copy(lessonsByPeriod = newCells)
        }
        return week.copy(days = newDays)
    }

    fun collectTeachersFromTimetables(timetables: List<TimetableWeek>): List<String> =
        TimetableAggregation.teachers(timetables)

    suspend fun buildTeacherTimetable(allClassWeeks: List<TimetableWeek>, teacherFullName: String): TimetableWeek? =
        TimetableAggregation.forTeacher(allClassWeeks, teacherFullName)
}
