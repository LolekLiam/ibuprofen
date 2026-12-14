package com.ravijol1.ibuprofen

import com.google.gson.Gson
import com.ravijol1.ibuprofen.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.time.LocalDate

class PersonalScheduleCacheTest {
    private class Store : AuthSessionStore {
        override var sessionGeneration: String? = "generation"
        override var accessToken: String? = "access"
        override var accessExpiration: String? = "2099-01-01T00:00:00Z"
        override var refreshToken: String? = "refresh"
        override var userName: String? = "Synthetic"
        override var userId: String? = "synthetic-account"
        override var schoolId: Int? = null
        override val deviceId = "synthetic-device"
        val cache = mutableMapOf<String, String>()
        override fun readSchedule(key: String) = cache[key]
        override fun writeSchedule(key: String, value: String) { cache[key] = value }
        override fun clear() { accessToken = null; refreshToken = null; userId = null; sessionGeneration = "logged-out"; cache.clear() }
    }
    private val gson = Gson()
    private val monday = LocalDate.of(2026, 10, 12)
    private val student = ChildProfile("synthetic-child", 1, 101, "Synthetic", "TEST-A", "School", "free")
    private fun fixture(name: String) = javaClass.getResource("/mobile/$name.json")!!.readText()
    private fun events() = gson.fromJson(fixture("events"), MobileTimetableResponse::class.java)
    private fun api(handler: (String) -> Response<*>): AuthApi = Proxy.newProxyInstance(
        AuthApi::class.java.classLoader, arrayOf(AuthApi::class.java)
    ) { _, method, _ -> handler(method.name) } as AuthApi

    @Test fun savedWeekFlagsFollowTheDateIncludingWeekends() {
        val weeks = listOf(
            MobileSchoolWeek(1, true, monday.toString(), monday.plusDays(4).toString()),
            MobileSchoolWeek(2, false, monday.plusWeeks(1).toString(), monday.plusWeeks(1).plusDays(4).toString()))
        assertEquals(1, schoolWeeksAtDate(weeks, monday.plusDays(6)).single { it.current }.index)
        assertEquals(2, schoolWeeksAtDate(weeks, monday.plusWeeks(1)).single { it.current }.index)
    }

    @Test fun profilesWeeksAndFullScheduleCanBeReadAfterRestartWhileOffline() = runBlocking {
        val store = Store()
        val live = AuthRepository(api { name -> when (name) {
            "getChildren" -> Response.success(gson.fromJson(fixture("children"), ChildrenResponse::class.java))
            "getSchoolWeeks" -> Response.success(gson.fromJson(fixture("weeks"), SchoolWeeksResponse::class.java))
            "getTimetableEvents" -> Response.success(events())
            else -> error("Unexpected request $name")
        } }, store)
        val profiles = live.getChildrenProfiles()
        val weeks = live.getSchoolWeeks(student.uuid)
        val schedule = live.getPersonalSchedule(student, monday, monday.plusDays(6))
        val offline = AuthRepository(api { error("Cached reads must not use the network") }, store)
        assertEquals(profiles, offline.cachedChildrenProfiles())
        assertEquals(weeks, offline.cachedSchoolWeeks(student.uuid))
        assertEquals(schedule, offline.cachedPersonalSchedule(student, monday, monday.plusDays(6)))
        assertNull(offline.cachedPersonalSchedule(student, monday.plusWeeks(1), monday.plusWeeks(1).plusDays(6)))
        assertNull(offline.cachedPersonalSchedule(student.copy(uuid = "other-child"), monday, monday.plusDays(6)))
        store.userId = "other-account"
        assertNull(offline.cachedChildrenProfiles())
        assertNull(offline.cachedPersonalSchedule(student, monday, monday.plusDays(6)))
    }

    @Test fun failedAndMalformedRefreshesPreserveSavedScheduleButExplicitEmptyEventsReplaceIt() = runBlocking {
        val store = Store()
        var response: Response<MobileTimetableResponse> = Response.success(events())
        val repo = AuthRepository(api { response }, store)
        val saved = repo.getPersonalSchedule(student, monday, monday.plusDays(6))
        response = Response.error(503, "offline".toResponseBody())
        assertTrue(runCatching { repo.getPersonalSchedule(student, monday, monday.plusDays(6)) }.isFailure)
        assertEquals(saved, repo.cachedPersonalSchedule(student, monday, monday.plusDays(6)))
        for (invalid in listOf("{}", """{"schedule":[],"events":[],"error":{"code":1}}""")) {
            response = Response.success(gson.fromJson(invalid, MobileTimetableResponse::class.java))
            assertTrue(runCatching { repo.getPersonalSchedule(student, monday, monday.plusDays(6)) }.isFailure)
            assertEquals(saved, repo.cachedPersonalSchedule(student, monday, monday.plusDays(6)))
        }
        response = Response.success(MobileTimetableResponse(emptyList(), emptyList()))
        val empty = repo.getPersonalSchedule(student, monday, monday.plusDays(6))
        assertTrue(empty.week.days.all { it.lessonsByPeriod.isEmpty() })
        assertEquals(empty, repo.cachedPersonalSchedule(student, monday, monday.plusDays(6)))
    }

    @Test fun invalidWeekResponseDoesNotEraseCachedWeekChoicesAndLogoutRemovesPersonalCache() = runBlocking {
        val store = Store()
        var response = Response.success(gson.fromJson(fixture("weeks"), SchoolWeeksResponse::class.java))
        val repo = AuthRepository(api { name -> if (name == "logout") Response.success(Unit) else response }, store)
        val saved = repo.getSchoolWeeks(student.uuid)
        response = Response.success(gson.fromJson("{}", SchoolWeeksResponse::class.java))
        assertTrue(runCatching { repo.getSchoolWeeks(student.uuid) }.isFailure)
        assertEquals(saved, repo.cachedSchoolWeeks(student.uuid))
        repo.logout()
        assertTrue(store.cache.isEmpty())
        assertNull(repo.cachedSchoolWeeks(student.uuid))
    }
}
