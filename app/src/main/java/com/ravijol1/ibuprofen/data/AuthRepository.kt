package com.ravijol1.ibuprofen.data

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.Response
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

class SessionExpiredException : IllegalStateException("Your session expired. Please sign in again.")
internal class StaleSessionException : CancellationException("The session changed while this request was running.")
class MobileProtocolException(message: String) : IllegalStateException(message)
class MobileApiException(val status: Int, message: String, val serverCode: Int? = null) : IllegalStateException(message)

object TokenExpiry {
    fun needsRefresh(expiration: String?, now: Instant = Instant.now()): Boolean {
        if (expiration.isNullOrBlank()) return true
        val date = sequenceOf(DateTimeFormatter.ISO_OFFSET_DATE_TIME, DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ"))
            .mapNotNull { runCatching { OffsetDateTime.parse(expiration, it).toInstant() }.getOrNull() }.firstOrNull()
            ?: return true
        return !date.isAfter(now.plusSeconds(60))
    }
}

class AuthRepository(private val api: AuthApi, private val store: AuthSessionStore) {
    data class Session(val accessToken: String, val refreshToken: String, val userName: String?,
        val userId: String?, val schoolId: Int?, val email: String? = null)
    companion object { private val refreshMutex = Mutex() }
    private data class SessionContext(val generation: String, val userId: String?)
    private fun sessionContextLocked(): SessionContext {
        val session = currentSession() ?: throw SessionExpiredException()
        val generation = store.sessionGeneration ?: java.util.UUID.randomUUID().toString().also { store.sessionGeneration = it }
        return SessionContext(generation, session.userId)
    }
    private suspend fun captureSession(): SessionContext = refreshMutex.withLock { sessionContextLocked() }
    private fun ensureCurrentSession(context: SessionContext) {
        if (store.sessionGeneration != context.generation || currentSession() == null) throw StaleSessionException()
    }

    suspend fun login(username: String, password: String, expectedUserId: String? = null): Session = withContext(Dispatchers.IO) {
        require(username.isNotBlank() && password.isNotEmpty()) { "Enter your username and password." }
        val body = successful(api.login(LoginRequest(username.trim(), password)))
        require(!body.accessToken?.token.isNullOrBlank() && !body.refreshToken.isNullOrBlank()) {
            "The server did not return a mobile session. Additional account verification may be required."
        }
        val verifiedId = body.user?.id?.toString() ?: JwtUtils.parsePayload(body.accessToken.token)?.userId
        require(expectedUserId == null || verifiedId == expectedUserId) { "Enter the password for the currently signed-in account." }
        refreshMutex.withLock {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (expectedUserId == null) store.clear()
            store.sessionGeneration = java.util.UUID.randomUUID().toString()
            saveTokens(body.accessToken, body.refreshToken)
            store.userName = listOfNotNull(body.user?.firstname, body.user?.lastname).filter { it.isNotBlank() }
                .joinToString(" ").ifBlank { body.user?.name ?: username.trim() }
            store.userEmail = body.user?.email ?: body.user?.username?.takeIf { '@' in it }
                ?: username.trim().takeIf { '@' in it }
            store.userId = verifiedId
            currentSession() ?: error("Could not save the mobile session.")
        }
    }

    private fun saveTokens(access: AccessToken, refresh: String) {
        store.accessToken = access.token
        store.accessExpiration = access.expirationDate
        store.refreshToken = refresh
        JwtUtils.parsePayload(access.token)?.schoolId?.toIntOrNull()?.let { store.schoolId = it }
    }

    fun currentSession(): Session? {
        val access = store.accessToken?.takeIf { it.isNotBlank() } ?: return null
        val refresh = store.refreshToken?.takeIf { it.isNotBlank() && it != "web" } ?: return null
        return Session(access, refresh, store.userName, store.userId, store.schoolId, store.userEmail)
    }

    suspend fun refreshAccountIdentity(childUuid: String? = null): Session? {
        val context = captureSession()
        val identity = authorized(context) { api.getAccountInfo(it, childUuid) }
        return refreshMutex.withLock {
            ensureCurrentSession(context)
            val own = listOfNotNull(identity.parent, identity.child).firstOrNull { it.userId == context.userId }
            if (own != null) {
                listOfNotNull(own.firstname, own.lastname).filter { it.isNotBlank() }.joinToString(" ")
                    .takeIf { it.isNotBlank() }?.let { store.userName = it }
                own.email?.takeIf { it.isNotBlank() }?.let { store.userEmail = it }
            }
            currentSession()
        }
    }

    suspend fun refreshIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        val context = try { captureSession() } catch (_: SessionExpiredException) { return@withContext false }
        val access = refreshMutex.withLock {
            ensureCurrentSession(context)
            if (!TokenExpiry.needsRefresh(store.accessExpiration)) return@withContext true
            store.accessToken
        }
        refreshAccess(context, access)
    }

    private suspend fun refreshAccess(context: SessionContext, failedAccess: String?): Boolean = refreshMutex.withLock {
        ensureCurrentSession(context)
        if (store.accessToken != failedAccess) return@withLock true
        val refresh = store.refreshToken ?: return@withLock false
        val response = api.refresh(RefreshRequest(refresh))
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        ensureCurrentSession(context)
        if (response.code() == 401 || response.code() == 403) {
            store.clear()
            return@withLock false
        }
        val body = successful(response)
        check(body.accessToken.token.isNotBlank() && body.refreshToken.isNotBlank()) { "Invalid session refresh response." }
        saveTokens(body.accessToken, body.refreshToken)
        true
    }

    suspend fun logout(): Boolean = withContext(Dispatchers.IO) {
        refreshMutex.withLock {
            try {
                store.accessToken?.let { api.logout(store.deviceId, "Bearer $it") }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                // Local logout also works when the device is offline.
            } finally { store.clear() }
        }
        true
    }

    private suspend fun <T> authorized(context: SessionContext? = null, call: suspend (String) -> Response<T>): T = withContext(Dispatchers.IO) {
        val request = context ?: captureSession()
        val initial = refreshMutex.withLock {
            ensureCurrentSession(request)
            store.accessToken to TokenExpiry.needsRefresh(store.accessExpiration)
        }
        if (initial.second && !refreshAccess(request, initial.first)) throw SessionExpiredException()
        var access = refreshMutex.withLock { ensureCurrentSession(request); requireNotNull(store.accessToken) }
        var response = call("Bearer $access")
        refreshMutex.withLock { ensureCurrentSession(request) }
        if (response.code() == 401) {
            if (!refreshAccess(request, access)) throw SessionExpiredException()
            access = refreshMutex.withLock { ensureCurrentSession(request); requireNotNull(store.accessToken) }
            response = call("Bearer $access")
            refreshMutex.withLock {
                ensureCurrentSession(request)
                if (response.code() == 401) {
                    // Another request may have refreshed this same login while the retry was in flight.
                    if (store.accessToken != access) throw StaleSessionException()
                    store.clear()
                    throw SessionExpiredException()
                }
            }
        }
        refreshMutex.withLock { ensureCurrentSession(request); successful(response) }
    }

    private data class CachedProfiles(val items: List<ChildProfile>)
    private val scheduleJson = com.google.gson.Gson()
    private fun scheduleKey(context: SessionContext, key: String) = "v1:${context.userId}:$key"

    private suspend fun <T> cachedScheduleData(key: String, type: Class<T>): T? = withContext(Dispatchers.IO) {
        // A slow token refresh may hold refreshMutex while the network is unavailable.
        val generation = store.sessionGeneration
        val session = currentSession() ?: return@withContext null
        val user = session.userId
        val value = runCatching { scheduleJson.fromJson(store.readSchedule("v1:$user:$key"), type) }.getOrNull()
        value.takeIf { generation == store.sessionGeneration && currentSession() != null }
    }

    private suspend fun saveScheduleData(context: SessionContext, key: String, value: Any) = withContext(Dispatchers.IO) {
        refreshMutex.withLock {
            ensureCurrentSession(context)
            // Cache failures must not hide a successful timetable response.
            runCatching { store.writeSchedule(scheduleKey(context, key), scheduleJson.toJson(value)) }
        }
    }

    internal suspend fun savedAt(key: String) = withContext(Dispatchers.IO) {
        store.savedAt("schedule:v1:${store.userId}:$key")
    }
    internal suspend fun gradesSavedAt(child: ChildProfile, plus: Boolean) = withContext(Dispatchers.IO) {
        store.savedAt("grades:${gradesKey(child.uuid, plus, child.schoolYear)}")
    }

    suspend fun cachedChildrenProfiles(): List<ChildProfile>? =
        cachedScheduleData("profiles", CachedProfiles::class.java)?.items

    suspend fun getChildrenProfiles(): List<ChildProfile> {
        val context = captureSession()
        val profiles = authorized(context) { api.getChildren(it) }.items.map { it.toProfile() }
        saveScheduleData(context, "profiles", CachedProfiles(profiles))
        return profiles
    }

    suspend fun cachedSchoolWeeks(childUuid: String): List<MobileSchoolWeek>? =
        cachedScheduleData("weeks:$childUuid", SchoolWeeksResponse::class.java)?.items

    suspend fun getSchoolWeeks(childUuid: String): List<MobileSchoolWeek> {
        val context = captureSession()
        val response = authorized(context) { api.getSchoolWeeks(it, childUuid) }
        val result = requiredItems(response.items, response.error, "school weeks").sortedBy { it.from }
        result.forEach { require(!LocalDate.parse(it.to).isBefore(LocalDate.parse(it.from))) }
        saveScheduleData(context, "weeks:$childUuid", SchoolWeeksResponse(result))
        return result
    }

    suspend fun cachedPersonalSchedule(child: ChildProfile, start: LocalDate, end: LocalDate): PersonalSchedule? {
        val response = cachedScheduleData("events:${child.uuid}:$start:$end", MobileTimetableResponse::class.java) ?: return null
        return withContext(Dispatchers.Default) { runCatching { MobileTimetableMapper.map(response, child, start, end) }.getOrNull() }
    }

    suspend fun getPersonalSchedule(child: ChildProfile, start: LocalDate, end: LocalDate, persist: Boolean = true): PersonalSchedule {
        val context = captureSession()
        val response = authorized(context) { api.getTimetableEvents(it, child.uuid, start.toString(), end.toString()) }
        val result = withContext(Dispatchers.Default) { MobileTimetableMapper.map(response, child, start, end) }
        if (persist) saveScheduleData(context, "events:${child.uuid}:$start:$end", response)
        return result
    }

    internal suspend fun cachedAbsences(childUuid: String): List<AbsenceDay>? =
        cachedScheduleData("absences:$childUuid", AbsencesResponse::class.java)?.items

    internal suspend fun getAbsences(childUuid: String): List<AbsenceDay> {
        val context = captureSession()
        val response = authorized(context) { api.getAbsences(it, childUuid) }
        val items = response.checkedItems()
        saveScheduleData(context, "absences:$childUuid", AbsencesResponse(items))
        return items
    }

    private fun gradesKey(childUuid: String, hasPlus: Boolean, schoolYear: String?, userId: String? = store.userId): String =
        "$userId:$childUuid:$hasPlus:${gradeSchoolYearStart(schoolYear, LocalDate.now(SCHOOL_ZONE))}"

    suspend fun cachedGrades(childUuid: String, hasPlus: Boolean, schoolYear: String?): MobileGrades? =
        withContext(Dispatchers.IO) {
            val generation = store.sessionGeneration
            if (currentSession() == null) return@withContext null
            val grades = runCatching { scheduleJson.fromJson(store.readGrades(gradesKey(childUuid, hasPlus, schoolYear)), MobileGrades::class.java) }.getOrNull()
            grades.takeIf { generation == store.sessionGeneration && currentSession() != null }
        }

    suspend fun getMobileGrades(childUuid: String, hasPlus: Boolean = false, schoolYear: String? = null,
        onProgress: (Int) -> Unit = {}): MobileGrades = withContext(Dispatchers.IO) {
        val context = captureSession()
        val result = fetchMobileGrades(context, childUuid, hasPlus, schoolYear, onProgress)
        refreshMutex.withLock {
            ensureCurrentSession(context)
            if (result.historyComplete) store.writeGrades(gradesKey(childUuid, hasPlus, schoolYear, context.userId), com.google.gson.Gson().toJson(result))
            result
        }
    }

    private suspend fun fetchMobileGrades(context: SessionContext, childUuid: String, hasPlus: Boolean = false, schoolYear: String? = null,
        onProgress: (Int) -> Unit = {}): MobileGrades {
        var notice: String? = null
        if (hasPlus) {
            try {
                val gradebook = authorized(context) { api.getGrades(it, childUuid) }
                return MobileGrades(subjects = requiredItems(gradebook.items, gradebook.error, "gradebook").sortedBy { it.name },
                    source = GradeSource.Plus)
            } catch (e: MobileApiException) {
                if (e.status != 403 && e.status != 404) throw e
                notice = "The full gradebook is unavailable for this profile. Showing grades recovered from notifications."
            }
        }
        val history = getNotificationGrades(context, childUuid, schoolYear, onProgress)
        return MobileGrades(subjects = history.subjects, source = GradeSource.Notifications,
            notice = notice, historyComplete = history.complete)
    }

    private suspend fun getNotificationGrades(context: SessionContext, childUuid: String, schoolYear: String?, onProgress: (Int) -> Unit): NotificationGradeHistory {
        val cutoff = gradeSchoolYearStart(schoolYear, LocalDate.now(SCHOOL_ZONE))
        val collected = mutableListOf<GradeNotification>()
        val cursors = mutableSetOf<Long>()
        var cursor: Long? = null
        var complete = false
        var page = 0
        while (true) {
            page++
            val items = try {
                val pageResult = authorized(context) { token -> cursor?.let { api.getOlderNotifications(token, childUuid, it) }
                    ?: api.getNotifications(token, childUuid) }
                requiredItems(pageResult.items, pageResult.error, "notification history")
            } catch (e: CancellationException) { throw e }
            catch (e: SessionExpiredException) { throw e }
            catch (e: Exception) {
                if (collected.isEmpty()) throw e
                break // Retain already loaded grades and report incomplete history.
            }
            onProgress(page)
            if (items.isEmpty()) { complete = true; break }
            collected += items
            if (items.any { notificationDate(it.createdAt)?.isBefore(cutoff) == true }) { complete = true; break }
            val next = items.last().id
            if (next <= 0 || (cursor != null && next >= cursor) || !cursors.add(next)) break
            cursor = next
        }
        return withContext(Dispatchers.Default) {
            NotificationGradeHistory(NotificationGradeParser.parse(collected, cutoff), complete)
        }
    }

    private fun <T> requiredItems(items: List<T>?, error: com.google.gson.JsonElement?, kind: String): List<T> {
        if (items == null || (error != null && !error.isJsonNull)) {
            throw MobileProtocolException("eAsistent returned an invalid $kind response. Saved grades were kept; try again later.")
        }
        return items
    }

    private fun <T> successful(response: Response<T>): T {
        if (!response.isSuccessful) {
            val text = response.errorBody()?.string()
            val payload = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
            val nested = payload?.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
            val message = listOfNotNull(nested, payload).firstNotNullOfOrNull { json ->
                listOf("user_message", "message", "developer_message").firstNotNullOfOrNull { key ->
                    json.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf(String::isNotBlank)
                }
            }
            val code = runCatching { nested?.get("code")?.asInt ?: payload?.get("code")?.asInt }.getOrNull()
            throw MobileApiException(response.code(), message ?: when (response.code()) {
                401 -> "Sign-in failed. Check your username and password."
                403 -> "This information is unavailable for your account."
                429 -> "Too many requests. Please try again in a moment."
                else -> "eAsistent returned HTTP ${response.code()}. Please try again."
            }, code)
        }
        return response.body() ?: error("eAsistent returned an empty response.")
    }
}
