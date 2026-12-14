package com.ravijol1.ibuprofen.data

internal object CachePolicy {
    const val PUBLIC = 15
    const val PERSONAL = 10
    const val GRADES = 30
    const val DIRECTORY = 24 * 60

    fun fresh(saved: Long, minutes: Int, now: Long = System.currentTimeMillis()) =
        saved > 0 && now - saved in 0 until minutes * 60_000L

    fun evictions(entries: Map<String, CacheEntry>, limit: Long, now: Long): List<String> {
        var bytes = entries.values.sumOf { it.bytes }
        return entries.keys.sortedBy { entries.getValue(it).saved }.filter { key ->
            val entry = entries.getValue(key)
            val remove = bytes > limit || (entry.saved > 0 && now - entry.saved > 120L * 86_400_000)
            if (remove) bytes -= entry.bytes
            remove
        }
    }
}

internal data class CacheEntry(val saved: Long, val bytes: Long)
