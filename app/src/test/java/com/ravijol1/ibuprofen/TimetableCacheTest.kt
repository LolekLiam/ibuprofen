package com.ravijol1.ibuprofen

import com.ravijol1.ibuprofen.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.time.LocalDate

class TimetableCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val date = LocalDate.of(2026, 10, 12)
    private fun fixture(name: String) = javaClass.getResource("/$name")!!.readText()
    private class Source(val school: String, var html: String) : EAsistentApi {
        var fail = false
        var calls = 0
        override suspend fun getSchoolPage(schoolKey: String): Response<String> {
            calls++
            return if (fail) Response.error(503, "offline".toResponseBody()) else Response.success(school)
        }
        override suspend fun getTimetable(schoolKey: String, classId: Int, professorId: Int, studentId: Int,
            classroomId: Int, weekId: Int, extracurriculars: Int): Response<String> {
            calls++
            return if (fail) Response.error(503, "offline".toResponseBody()) else Response.success(html)
        }
    }
    private fun source() = Source(fixture("school.html"), fixture("timetable-print.html"))

    @Test fun automaticRefreshExpiresAtTheBoundaryAndRejectsFutureTimestamps() {
        for (minutes in listOf(CachePolicy.PERSONAL, CachePolicy.PUBLIC, CachePolicy.GRADES, CachePolicy.DIRECTORY)) {
            val due = 1000L + minutes * 60_000L
            assertTrue(CachePolicy.fresh(1000, minutes, due - 1))
            assertFalse(CachePolicy.fresh(1000, minutes, due))
            assertFalse(CachePolicy.fresh(1000, minutes, 999))
            assertFalse(CachePolicy.fresh(0, minutes, 1))
        }
    }

    @Test fun sizeAndAgePruningKeepTheMostRecentEntries() {
        val now = 150L * 86_400_000
        val entries = mapOf("new" to CacheEntry(now, 60), "old" to CacheEntry(now - 1, 50), "expired" to CacheEntry(1, 10))
        assertEquals(listOf("expired", "old"), CachePolicy.evictions(entries, 100, now))
        assertEquals(listOf("expired"), CachePolicy.evictions(entries, 500, now))
    }

    @Test fun directoriesKeepEarlierChoicesAcrossWeeksAndClearRemovesSavedData() = runBlocking {
        val source = source()
        val repo = TimetableRepository(source, PublicTimetableCache(folder.newFolder())) { date }
        val school = SchoolMeta("school", listOf(ClassInfo(101, "TEST-A")))
        val original = repo.publicDirectory(school, 7).first
        source.html = source.html.replace("TEST-R1", "TEST-R9").replace("R. Sample", "New Teacher")
        val later = repo.publicDirectory(school, 8).first
        assertTrue(later.teachers.containsAll(original.teachers))
        assertTrue(later.rooms.containsAll(original.rooms))
        assertTrue("TEST-R9" in later.rooms)
        assertTrue("New Teacher" in later.teachers)
        assertTrue(repo.diskBytes() > 0)
        repo.clearSaved()
        assertNull(repo.cachedDirectory("school"))
        assertEquals(0L, repo.diskBytes())
    }

    @Test fun viewedWeekAndMetadataSurviveRepositoryRestartWithoutNetwork() = runBlocking {
        val storage = folder.newFolder()
        val source = source()
        val first = TimetableRepository(source, PublicTimetableCache(storage)) { date }
        val meta = first.loadSchoolMeta("school")
        val week = first.loadTimetableWeek("school", 101, 7)
        val calls = source.calls
        source.fail = true
        val restarted = TimetableRepository(source, PublicTimetableCache(storage)) { date }
        assertEquals(meta, restarted.cachedSchoolMeta("school"))
        assertEquals(week, restarted.cachedTimetableWeek("school", 101, 7))
        assertNull(restarted.cachedTimetableWeek("school", 102, 7))
        assertNull(restarted.cachedTimetableWeek("school", 101, 8))
        assertEquals(calls, source.calls)
    }

    @Test fun refreshUpdatesSavedWeekAndFailureKeepsLastSuccessfulSnapshot() = runBlocking {
        val source = source()
        val repo = TimetableRepository(source, PublicTimetableCache(folder.newFolder())) { date }
        val old = repo.loadTimetableWeek("school", 101, 7)
        source.html = source.html.replace("TEST-R1", "TEST-R9")
        val fresh = repo.loadTimetableWeek("school", 101, 7, refresh = true)
        assertNotEquals(old, fresh)
        assertEquals(fresh, repo.cachedTimetableWeek("school", 101, 7))
        source.fail = true
        assertTrue(runCatching { repo.loadTimetableWeek("school", 101, 7, refresh = true) }.isFailure)
        assertEquals(fresh, repo.cachedTimetableWeek("school", 101, 7))
    }

    @Test fun schoolSourceAndAcademicYearHaveSeparateCaches() = runBlocking {
        val storage = folder.newFolder()
        val repo = TimetableRepository(source(), PublicTimetableCache(storage)) { date }
        repo.loadTimetableWeek("school", 101, 7)
        assertNull(repo.cachedTimetableWeek("another-school", 101, 7))
        val proxy = java.lang.reflect.Proxy.newProxyInstance(IbuprofenProxyApi::class.java.classLoader,
            arrayOf(IbuprofenProxyApi::class.java)) { _, method, _ ->
                if (method.name == "toString") "Synthetic offline proxy"
                else Response.error<Any>(503, "offline".toResponseBody())
            } as IbuprofenProxyApi
        repo.setProxy(proxy, "http://first-server:8080")
        assertNull(repo.cachedTimetableWeek("school", 101, 7))
        repo.loadTimetableWeek("school", 101, 7) // Direct fallback is stored under the selected server.
        repo.setProxy(proxy, "http://second-server:8080")
        assertNull(repo.cachedTimetableWeek("school", 101, 7))
        repo.setProxy(proxy, "http://first-server:8080")
        assertNotNull(repo.cachedTimetableWeek("school", 101, 7))
        repo.setProxy(null) // Direct source retains its own saved data.
        assertNotNull(repo.cachedTimetableWeek("school", 101, 7))
        val newYear = TimetableRepository(source(), PublicTimetableCache(storage)) { date.plusYears(1) }
        assertNull(newYear.cachedTimetableWeek("school", 101, 7))
    }

    @Test fun teacherAndRoomListsPersistWithoutSavingAllScannedClassTimetables() = runBlocking {
        val storage = folder.newFolder()
        val source = source()
        val repo = TimetableRepository(source, PublicTimetableCache(storage)) { date }
        val school = SchoolMeta("school", listOf(ClassInfo(101, "TEST-A"), ClassInfo(102, "TEST-B")))
        val (directory, result) = repo.publicDirectory(school, 7)
        assertTrue(directory.teachers.isNotEmpty())
        assertTrue(directory.rooms.isNotEmpty())
        assertNull(repo.cachedTimetableWeek("school", 101, 7))
        assertNull(repo.cachedTimetableWeek("school", 102, 7))
        val teacher = directory.teachers.first()
        val selected = TimetableAggregation.forTeacher(result.weeks, teacher)!!
        repo.saveEntityWeek("school", "teacher", teacher, 7, selected)
        val restarted = TimetableRepository(source, PublicTimetableCache(storage)) { date }
        source.fail = true
        assertEquals(directory, restarted.cachedDirectory("school"))
        assertEquals(selected, restarted.cachedEntityWeek("school", "teacher", teacher, 7))
        assertNull(restarted.cachedEntityWeek("school", "room", directory.rooms.first(), 7))
    }

    @Test fun corruptFileIsACacheMissAndCanBeReplaced() = runBlocking {
        val storage = folder.newFolder()
        val repo = TimetableRepository(source(), PublicTimetableCache(storage)) { date }
        val week = repo.loadTimetableWeek("school", 101, 7)
        storage.listFiles()!!.forEach { it.writeText("broken{") }
        assertNull(repo.cachedTimetableWeek("school", 101, 7))
        repo.loadTimetableWeek("school", 101, 7, refresh = true)
        assertEquals(week, repo.cachedTimetableWeek("school", 101, 7))
    }

    @Test fun cachedMetadataAdvancesCurrentWeekAcrossAnOfflineWeekend() = runBlocking {
        val storage = folder.newFolder()
        val first = TimetableRepository(source(), PublicTimetableCache(storage)) { date }
        val saved = first.loadSchoolMeta("school")
        val later = TimetableRepository(source(), PublicTimetableCache(storage)) { date.plusWeeks(1) }
        assertEquals(saved.currentWeekId!! + 1, later.cachedSchoolMeta("school")!!.currentWeekId)
    }
}
