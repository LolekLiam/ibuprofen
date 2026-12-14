package com.ravijol1.ibuprofen

import com.google.gson.Gson
import com.ravijol1.ibuprofen.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Synthetic responses and controlled latches reproduce request/session races without live accounts. */
class AuthSessionConcurrencyTest {
    private class Store : AuthSessionStore {
        override var sessionGeneration: String? = UUID.randomUUID().toString()
        override var accessToken: String? = "original-access"
        override var accessExpiration: String? = "2099-01-01T00:00:00Z"
        override var refreshToken: String? = "original-refresh"
        override var userName: String? = "Example"
        override var userEmail: String? = null
        override var userId: String? = "1"
        override var schoolId: Int? = null
        override val deviceId = "synthetic-device"
        val grades = ConcurrentHashMap<String, String>()
        override fun readGrades(key: String) = grades[key]
        override fun writeGrades(key: String, value: String) { grades[key] = value }
        val schedules = ConcurrentHashMap<String, String>()
        override fun readSchedule(key: String) = schedules[key]
        override fun writeSchedule(key: String, value: String) { schedules[key] = value }
        override fun clear() {
            sessionGeneration = UUID.randomUUID().toString()
            accessToken = null; refreshToken = null; userId = null; userName = null; userEmail = null; grades.clear(); schedules.clear()
        }
    }
    private fun api(handler: (String, Array<out Any?>) -> Response<*>): AuthApi = Proxy.newProxyInstance(
        AuthApi::class.java.classLoader, arrayOf(AuthApi::class.java)
    ) { _, method, args -> handler(method.name, args ?: emptyArray()) } as AuthApi
    private fun newLogin() = Gson().fromJson("""{
        "access_token":{"token":"new-login-access","expiration_date":"2099-01-01T00:00:00Z"},
        "refresh_token":"new-login-refresh","user":{"id":2,"name":"Example new account"}
    }""", LoginResponse::class.java)
    private fun rejected() = Response.error<ChildrenResponse>(401, "{}".toResponseBody())
    private suspend fun await(latch: CountDownLatch) { assertTrue("Timed out waiting for controlled request", withContext(Dispatchers.IO) { latch.await(10, TimeUnit.SECONDS) }) }


    @Test fun offlineScheduleReadDoesNotWaitForTokenRefresh() = runBlocking {
        val store = Store()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = AuthRepository(api { name, _ -> when (name) {
            "getSchoolWeeks" -> Response.success(SchoolWeeksResponse(listOf(
                MobileSchoolWeek(1, true, "2026-10-12", "2026-10-16"))))
            "refresh" -> {
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                Response.success(RefreshResponse(AccessToken("new", "2099-01-01T00:00:00Z"), "rotated", null))
            }
            else -> error(name)
        } }, store)
        val weeks = repo.getSchoolWeeks("child")
        store.accessExpiration = null
        val refresh = async(Dispatchers.IO) { repo.refreshIfNeeded() }
        try {
            await(started)
            assertEquals(weeks, withTimeout(2000) { repo.cachedSchoolWeeks("child") })
        } finally { release.countDown() }
        assertTrue(refresh.await())
    }

    @Test fun delayedPersonalDataCannotBeCachedAfterAnotherAccountSignsIn() = runBlocking {
        for (endpoint in listOf("getChildren", "getSchoolWeeks", "getTimetableEvents")) {
            val store = Store(); val started = CountDownLatch(1); val release = CountDownLatch(1)
            val api = api { name, _ -> when (name) {
                endpoint -> {
                    started.countDown(); check(release.await(10, TimeUnit.SECONDS))
                    val json = Gson()
                    fun fixture(name: String) = javaClass.getResource("/mobile/$name.json")!!.readText()
                    when (name) {
                        "getChildren" -> Response.success(json.fromJson(fixture("children"), ChildrenResponse::class.java))
                        "getSchoolWeeks" -> Response.success(json.fromJson(fixture("weeks"), SchoolWeeksResponse::class.java))
                        else -> Response.success(json.fromJson(fixture("events"), MobileTimetableResponse::class.java))
                    }
                }
                "login" -> Response.success(newLogin())
                else -> error("Unexpected request $name")
            } }
            val repo = AuthRepository(api, store)
            val request = async(Dispatchers.Default) { runCatching { when (endpoint) {
                "getChildren" -> repo.getChildrenProfiles()
                "getSchoolWeeks" -> repo.getSchoolWeeks("old-profile")
                else -> repo.getPersonalSchedule(ChildProfile("old-profile", 1, 101, null, null, null, null),
                    java.time.LocalDate.of(2026, 10, 12), java.time.LocalDate.of(2026, 10, 18))
            } } }
            try {
                await(started); repo.login("example", "synthetic-password"); release.countDown()
                assertTrue("$endpoint must reject the old response", request.await().exceptionOrNull() is StaleSessionException)
                assertTrue(store.schedules.isEmpty())
            } finally { release.countDown() }
        }
    }

    @Test fun oldRetryCannotClearANewLoginAcrossRepositoryInstances() = runBlocking {
        val store = Store(); val retry = CountDownLatch(1); val release = CountDownLatch(1); val requests = AtomicInteger()
        val api = api { name, _ -> when (name) {
            "getChildren" -> { if (requests.incrementAndGet() == 2) { retry.countDown(); check(release.await(10, TimeUnit.SECONDS)) }; rejected() }
            "refresh" -> Response.success(RefreshResponse(AccessToken("old-refreshed-access", "2099-01-01T00:00:00Z"), "old-rotated-refresh", null))
            "login" -> Response.success(newLogin())
            else -> error("Unexpected request $name")
        } }
        val older = AuthRepository(api, store); val newer = AuthRepository(api, store)
        val request = async(Dispatchers.Default) { runCatching { older.getChildrenProfiles() } }
        try {
            await(retry)
            val accepted = newer.login("example", "synthetic-password")
            release.countDown()
            assertTrue(request.await().exceptionOrNull() is StaleSessionException)
            assertEquals(accepted, newer.currentSession())
            assertEquals("new-login-refresh", store.refreshToken)
        } finally { release.countDown() }
    }

    @Test fun staleFirst401DoesNotRetryUsingTheNewAccountsTokens() = runBlocking {
        val store = Store(); val started = CountDownLatch(1); val release = CountDownLatch(1); val refreshes = AtomicInteger(); val requests = AtomicInteger()
        val api = api { name, _ -> when (name) {
            "getChildren" -> { requests.incrementAndGet(); started.countDown(); check(release.await(10, TimeUnit.SECONDS)); rejected() }
            "login" -> Response.success(newLogin())
            "refresh" -> { refreshes.incrementAndGet(); error("A stale request must not refresh the new account") }
            else -> error("Unexpected request $name")
        } }
        val repo = AuthRepository(api, store)
        val request = async(Dispatchers.Default) { runCatching { repo.getChildrenProfiles() } }
        try {
            await(started); repo.login("example", "synthetic-password"); release.countDown()
            assertTrue(request.await().exceptionOrNull() is StaleSessionException)
            assertEquals(1, requests.get()); assertEquals(0, refreshes.get())
            assertEquals("new-login-access", store.accessToken)
        } finally { release.countDown() }
    }

    @Test fun oldSuccessfulGradesCannotBeReturnedOrCachedForANewLogin() = runBlocking {
        val store = Store(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        val api = api { name, _ -> when (name) {
            "getGrades" -> { started.countDown(); check(release.await(10, TimeUnit.SECONDS)); Response.success(GradesResponse(emptyList())) }
            "login" -> Response.success(newLogin())
            else -> error("Unexpected request $name")
        } }
        val repo = AuthRepository(api, store)
        val request = async(Dispatchers.Default) { runCatching { repo.getMobileGrades("old-profile", true, "2026/27") } }
        try {
            await(started); repo.login("example", "synthetic-password"); release.countDown()
            assertTrue(request.await().exceptionOrNull() is StaleSessionException)
            assertTrue(store.grades.isEmpty())
            assertEquals("2", store.userId)
        } finally { release.countDown() }
    }

    @Test fun anotherRefreshWithinTheSameLoginIsNotClearedByAnOlderRetry() = runBlocking {
        val store = Store(); val retry = CountDownLatch(1); val release = CountDownLatch(1); val requests = AtomicInteger(); val refreshes = AtomicInteger()
        val api = api { name, _ -> when (name) {
            "getChildren" -> { if (requests.incrementAndGet() == 2) { retry.countDown(); check(release.await(10, TimeUnit.SECONDS)) }; rejected() }
            "refresh" -> Response.success(RefreshResponse(AccessToken("rotated-${refreshes.incrementAndGet()}", "2099-01-01T00:00:00Z"), "rotated-refresh", null))
            else -> error("Unexpected request $name")
        } }
        val repo = AuthRepository(api, store); val request = async(Dispatchers.Default) { runCatching { repo.getChildrenProfiles() } }
        try {
            await(retry)
            store.accessExpiration = "2000-01-01T00:00:00Z"
            assertTrue(AuthRepository(api, store).refreshIfNeeded())
            release.countDown()
            assertTrue(request.await().exceptionOrNull() is StaleSessionException)
            assertEquals("rotated-2", store.accessToken)
        } finally { release.countDown() }
    }

    @Test fun concurrent401sStillShareOneRefresh() = runBlocking {
        val store = Store(); val both = CountDownLatch(2); val refreshes = AtomicInteger()
        val api = api { name, args -> when (name) {
            "getChildren" -> if (args[0] == "Bearer original-access") {
                both.countDown(); check(both.await(10, TimeUnit.SECONDS)); rejected()
            } else Response.success(ChildrenResponse(emptyList()))
            "refresh" -> { refreshes.incrementAndGet(); Response.success(RefreshResponse(AccessToken("rotated", "2099-01-01T00:00:00Z"), "rotated-refresh", null)) }
            else -> error("Unexpected request $name")
        } }
        val generation = store.sessionGeneration
        val first = async(Dispatchers.Default) { AuthRepository(api, store).getChildrenProfiles() }
        val second = async(Dispatchers.Default) { AuthRepository(api, store).getChildrenProfiles() }
        assertTrue(first.await().isEmpty()); assertTrue(second.await().isEmpty())
        assertEquals(1, refreshes.get()); assertEquals(generation, store.sessionGeneration)
    }

    @Test fun oldResponseAfterLogoutDoesNotRestoreTheSession() = runBlocking {
        val store = Store(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        val api = api { name, _ -> when (name) {
            "getChildren" -> { started.countDown(); check(release.await(10, TimeUnit.SECONDS)); Response.success(ChildrenResponse(emptyList())) }
            "logout" -> Response.success(Unit)
            else -> error("Unexpected request $name")
        } }
        val repo = AuthRepository(api, store)
        val request = async(Dispatchers.Default) { runCatching { repo.getChildrenProfiles() } }
        try {
            await(started); repo.logout(); release.countDown()
            assertTrue(request.await().exceptionOrNull() is StaleSessionException)
            assertNull(repo.currentSession())
        } finally { release.countDown() }
    }
}
