package com.ravijol1.ibuprofen.data

import android.content.Context
import androidx.core.content.edit

class TokenStore(context: Context) : AuthSessionStore {
    private val app = context.applicationContext
    private val prefs = SecurePreferences.open(context, PREF_NAME)

    override var sessionGeneration: String?
        get() = prefs.getString("session_generation", null)
        set(value) { prefs.edit { putString("session_generation", value) } }

    override var accessToken: String?
        get() = prefs.getString(KEY_ACCESS, null)
        set(value) { prefs.edit { putString(KEY_ACCESS, value) } }

    override var accessExpiration: String?
        get() = prefs.getString(KEY_ACCESS_EXP, null)
        set(value) { prefs.edit { putString(KEY_ACCESS_EXP, value) } }

    override var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH, null)
        set(value) { prefs.edit { putString(KEY_REFRESH, value) } }

    override var userName: String?
        get() = prefs.getString(KEY_USER_NAME, null)
        set(value) { prefs.edit { putString(KEY_USER_NAME, value) } }

    override var userEmail: String?
        get() = prefs.getString("user_email", null)
        set(value) { prefs.edit { putString("user_email", value) } }

    override var userId: String?
        get() = prefs.getString(KEY_USER_ID, null)
        set(value) { prefs.edit { putString(KEY_USER_ID, value) } }

    override var schoolId: Int?
        get() = prefs.getInt(KEY_SCHOOL_ID, -1).takeIf { it >= 0 }
        set(value) { prefs.edit { putInt(KEY_SCHOOL_ID, value ?: -1) } }

    override val deviceId: String
        get() = prefs.getString("device_id", null) ?: ("ibuprofen-" + java.util.UUID.randomUUID()).also {
            prefs.edit { putString("device_id", it) }
        }

    override fun readGrades(key: String): String? = synchronized(lock) { cache().getString("grades:$key", null) }
    override fun writeGrades(key: String, value: String) { save("grades:$key", value) }

    override fun readSchedule(key: String): String? = synchronized(lock) { cache().getString("schedule:$key", null) }
    override fun writeSchedule(key: String, value: String) { save("schedule:$key", value) }

    override fun savedAt(key: String) = synchronized(lock) { cache().getLong("time:$key", 0L) }
    private fun cache(): android.content.SharedPreferences {
        existing?.let { return it }
        val storage = SecurePreferences.open(app, "offline_school_data")
        if (!prefs.getBoolean("cache_migrated", false)) {
            val legacy = prefs.all.filterKeys { it.startsWith("grades:") || it.startsWith("schedule:") }
            val migration = storage.edit()
            legacy.forEach { (key, value) -> if (value is String && !storage.contains(key)) migration.putString(key, value) }
            if (migration.commit()) prefs.edit {
                legacy.keys.forEach { remove(it) }
                putBoolean("cache_migrated", true)
            }
        }
        entries.clear()
        storage.all.forEach { (key, value) ->
            if (value is String) entries[key] = CacheEntry(storage.getLong("time:$key", 0L), value.toByteArray().size.toLong())
        }
        existing = storage
        return storage
    }

    private fun save(key: String, value: String) = synchronized(lock) {
        val storage = cache()
        val now = System.currentTimeMillis()
        val bytes = value.toByteArray().size.toLong()
        if (bytes > LIMIT) return@synchronized
        entries[key] = CacheEntry(now, bytes)
        storage.edit {
            putString(key, value)
            putLong("time:$key", now)
            CachePolicy.evictions(entries, LIMIT, now).forEach {
                entries.remove(it)
                remove(it)
                remove("time:$it")
            }
        }
    }

    internal fun cacheBytes() = synchronized(lock) {
        cache()
        entries.values.sumOf { it.bytes }
    }
    internal fun clearCache() = synchronized(lock) {
        cache().edit { clear() }
        entries.clear()
    }

    override fun clear() {
        val id = deviceId
        clearCache()
        prefs.edit { clear(); putString("device_id", id); putString("session_generation", java.util.UUID.randomUUID().toString()) }
    }

    companion object {
        private const val LIMIT = 8L * 1024 * 1024
        private val entries = mutableMapOf<String, CacheEntry>()
        private val lock = Any()
        private var existing: android.content.SharedPreferences? = null
        private const val PREF_NAME = "auth_tokens"
        private const val KEY_ACCESS = "access_token"
        private const val KEY_ACCESS_EXP = "access_exp"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_SCHOOL_ID = "school_id"
    }
}
