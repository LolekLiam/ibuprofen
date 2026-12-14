package com.ravijol1.ibuprofen.data

import com.google.gson.Gson
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime

/** Public data only. Private account data uses AuthSessionStore's encrypted storage. */
class PublicTimetableCache(private val directory: File) {
    private val gson = Gson()

    @Synchronized
    internal fun <T> read(key: String, type: Class<T>): T? = runCatching {
        gson.fromJson(file(key).readText(), type)
    }.getOrNull()

    @Synchronized
    internal fun write(key: String, value: Any) {
        // A full/temporarily unavailable disk must not prevent viewing a successful response.
        runCatching {
            directory.mkdirs()
            val target = file(key)
            val temporary = File(directory, "${target.name}.tmp")
            temporary.writeText(gson.toJson(value))
            check(temporary.renameTo(target))
            trim()
        }
    }

    @Synchronized fun saved(key: String) = file(key).lastModified()
    @Synchronized fun bytes() = directory.listFiles().orEmpty().sumOf { it.length() }
    @Synchronized fun clear() { directory.listFiles().orEmpty().forEach { it.delete() } }

    private fun trim() {
        val entries = directory.listFiles().orEmpty().associate { it.name to CacheEntry(it.lastModified(), it.length()) }
        CachePolicy.evictions(entries, 24L * 1024 * 1024, System.currentTimeMillis()).forEach { File(directory, it).delete() }
    }

    private fun file(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(directory, "$hash.json")
    }
}

internal data class CachedSchoolMeta(val meta: SchoolMeta, val savedOn: String)

internal data class PublicDirectory(val teachers: List<String>, val rooms: List<String>)

// Explicit wire types avoid reflection into java.time and Kotlin range/sealed classes.
internal data class CachedPublicWeek(val classId: Int, val start: String, val end: String, val days: List<CachedPublicDay>) {
    fun toDomain() = TimetableWeek(classId, LocalDate.parse(start), LocalDate.parse(end), days.map { day ->
        TimetableDay(LocalDate.parse(day.date), day.cells.map { cell ->
            if (cell == null) PeriodCell.Empty else PeriodCell.WithLessons(cell.period,
                LocalTime.parse(cell.start)..LocalTime.parse(cell.end), cell.lessons)
        })
    })
    companion object {
        fun from(week: TimetableWeek) = CachedPublicWeek(week.classId, week.weekStart.toString(), week.weekEnd.toString(),
            week.days.map { day -> CachedPublicDay(day.date.toString(), day.lessonsByPeriod.map { cell ->
                when (cell) {
                    PeriodCell.Empty -> null
                    is PeriodCell.WithLessons -> CachedPublicCell(cell.periodNumber, cell.timeRange.start.toString(),
                        cell.timeRange.endInclusive.toString(), cell.lessons)
                }
            }) })
    }
}
internal data class CachedPublicDay(val date: String, val cells: List<CachedPublicCell?>)
internal data class CachedPublicCell(val period: Int, val start: String, val end: String, val lessons: List<Lesson>)
