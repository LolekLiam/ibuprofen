package com.ravijol1.ibuprofen.data

import android.content.Context
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class SettingsStore(context: Context) { 
    private val prefs = SecurePreferences.open(context, PREF_NAME)

    var updateChecksEnabled: Boolean
        get() = prefs.getBoolean("update_checks", true)
        set(value) { prefs.edit { putBoolean("update_checks", value) } }
    var updateLastAttempt: Long
        get() = prefs.getLong("update_last_attempt", 0)
        set(value) { prefs.edit { putLong("update_last_attempt", value) } }
    var availableUpdateTag: String?
        get() = prefs.getString("available_update", null)
        set(value) { prefs.edit { putString("available_update", value) } }
    var dismissedUpdateTag: String?
        get() = prefs.getString("dismissed_update", null)
        set(value) { prefs.edit { putString("dismissed_update", value) } }

    // Both timetable screens share this append-only order, even after changing weeks.
    internal var weeklySubjects by mutableStateOf(
        prefs.getString("weekly_subject_colors", null)?.let {
            runCatching { com.google.gson.Gson().fromJson(it, Array<String>::class.java).toList() }.getOrNull()
        }.orEmpty()
    )
        private set

    internal fun rememberWeeklySubjects(keys: Set<String>) {
        val updated = assignSubjectSlots(weeklySubjects, keys).keys.toList()
        if (updated == weeklySubjects) return
        weeklySubjects = updated
        prefs.edit { putString("weekly_subject_colors", com.google.gson.Gson().toJson(updated)) }
    }

    fun scheduleWeekView(studentUuid: String): Boolean = prefs.getBoolean("schedule_week_view:$studentUuid", false)
    fun setScheduleWeekView(studentUuid: String, enabled: Boolean) {
        prefs.edit { putBoolean("schedule_week_view:$studentUuid", enabled) }
    }

    fun publicWeekView(schoolKey: String): Boolean = prefs.getBoolean("public_week_view:$schoolKey", false)
    fun setPublicWeekView(schoolKey: String, enabled: Boolean) {
        prefs.edit { putBoolean("public_week_view:$schoolKey", enabled) }
    }

    internal fun personalGroups(studentUuid: String, schoolYear: String? = null): PersonalGroups = runCatching {
        val json = prefs.getString(groupPreferencesKey(studentUuid, schoolYear), null) ?: return@runCatching PersonalGroups()
        val data = com.google.gson.Gson().fromJson(json, PersonalGroups::class.java)
        // Reject malformed/incomplete preference records instead of hiding classes unexpectedly.
        require(data.subjects.all { it.key.isNotBlank() && it.variants.all { v -> v.key.isNotBlank() } })
        require(data.choices.values.all { it.knownVariants.none(String::isBlank) })
        data.copy(entryChoices = data.entryChoices.orEmpty().filterValues { it.isNotEmpty() })
    }.getOrDefault(PersonalGroups())

    internal fun setPersonalGroups(studentUuid: String, schoolYear: String?, groups: PersonalGroups) {
        prefs.edit { putString(groupPreferencesKey(studentUuid, schoolYear), com.google.gson.Gson().toJson(groups)) }
    }

    var paletteName: String?
        get() = prefs.getString("theme_palette", null)
        set(value) { prefs.edit { putString("theme_palette", value) } }

    var themeMode: String
        get() = prefs.getString("theme_mode", "System")?.takeIf { it in listOf("System", "Light", "Dark") } ?: "System"
        set(value) { prefs.edit { putString("theme_mode", value) } }

    var remindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_REMINDERS_ENABLED, false)
        set(value) { prefs.edit { putBoolean(KEY_REMINDERS_ENABLED, value) } }

    var selectedChildUuid: String?
        get() = prefs.getString(KEY_CHILD_UUID, null)
        set(value) { prefs.edit { putString(KEY_CHILD_UUID, value) } }

    var selectedChildStudentId: Int?
        get() = prefs.getInt(KEY_CHILD_STUDENT_ID, -1).takeIf { it >= 0 }
        set(value) { prefs.edit { putInt(KEY_CHILD_STUDENT_ID, value ?: -1) } }

    var selectedChildClassId: Int?
        get() = prefs.getInt(KEY_CHILD_CLASS_ID, -1).takeIf { it >= 0 }
        set(value) { prefs.edit { putInt(KEY_CHILD_CLASS_ID, value ?: -1) } }

    var lastReminderStartEpoch: Long?
        get() = prefs.getLong(KEY_LAST_REMINDER_EPOCH, -1L).takeIf { it >= 0 }
        set(value) { prefs.edit { putLong(KEY_LAST_REMINDER_EPOCH, value ?: -1L) } }

    var selectedPublicClassId: Int?
        get() = prefs.getInt("public_class_id", -1).takeIf { it > 0 }
        set(value) { prefs.edit { putInt("public_class_id", value ?: -1) } }

    var proxyEnabled: Boolean
        get() = prefs.getBoolean(KEY_PROXY_ENABLED, false)
        set(value) { prefs.edit { putBoolean(KEY_PROXY_ENABLED, value) } }

    var proxyUrl: String
        get() = prefs.getString(KEY_PROXY_URL, "") ?: ""
        set(value) { prefs.edit { putString(KEY_PROXY_URL, value) } }

    fun adminToken(server: String): String? = if (prefs.getString("admin_server", null) == server)
        prefs.getString("admin_token", null) else null

    fun saveAdminSession(server: String, token: String) {
        prefs.edit { putString("admin_server", server); putString("admin_token", token) }
    }

    fun clearAdminSession(server: String) {
        if (prefs.getString("admin_server", null) == server) prefs.edit { remove("admin_token"); remove("admin_server") }
    }

    fun preferredChild(account: String?) = account?.let { prefs.getString("preferred_child:$it", null) }
    fun rememberChild(account: String?, uuid: String) {
        if (account != null) prefs.edit { putString("preferred_child:$account", uuid) }
    }

    fun clearChild() {
        selectedChildUuid = null
        selectedChildStudentId = null
        selectedChildClassId = null
        lastReminderStartEpoch = null
    }

    companion object {
        private const val PREF_NAME = "app_settings"
        private const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        private const val KEY_CHILD_UUID = "selected_child_uuid"
        private const val KEY_CHILD_STUDENT_ID = "selected_child_student_id"
        private const val KEY_CHILD_CLASS_ID = "selected_child_class_id"
        private const val KEY_LAST_REMINDER_EPOCH = "last_reminder_start_epoch"
        private const val KEY_PROXY_ENABLED = "proxy_enabled"
        private const val KEY_PROXY_URL = "proxy_url"
    }
}
