package com.ravijol1.ibuprofen.data

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import java.time.LocalDate

data class AbsencesResponse(val items: List<AbsenceDay>?, val error: JsonElement? = null) {
    internal fun checkedItems(): List<AbsenceDay> {
        if (items == null || (error != null && !error.isJsonNull) || items.any { !it.valid() }) {
            throw MobileProtocolException("eAsistent returned an invalid absence history.")
        }
        return items.sortedByDescending { it.date }
    }
}

internal enum class AbsenceStatus(val label: String) {
    Excused("Excused"), Unexcused("Unexcused"), Unprocessed("Unprocessed")
}

data class AbsenceDay(
    val date: String?,
    @SerializedName("missing_count") val total: Int?,
    @SerializedName("excused_count") val excused: Int?,
    @SerializedName("not_excused_count") val unexcused: Int?,
    val hours: List<AbsenceLesson?>? = null
) {
    internal fun valid(): Boolean = runCatching { LocalDate.parse(date) }.isSuccess &&
        total != null && excused != null && unexcused != null &&
        excused >= 0 && unexcused >= 0 && total >= excused.toLong() + unexcused

    internal fun hours(status: AbsenceStatus): Int = when (status) {
        AbsenceStatus.Excused -> excused ?: 0
        AbsenceStatus.Unexcused -> unexcused ?: 0
        AbsenceStatus.Unprocessed -> (total ?: 0) - (excused ?: 0) - (unexcused ?: 0)
    }
}

data class AbsenceLesson(
    @SerializedName("class_name") val subject: String?,
    @SerializedName("class_short_name") val shortName: String?,
    val from: String?,
    val to: String?,
    val state: String?
) {
    internal val status: AbsenceStatus?
        get() = when (state?.lowercase()) {
            "excused" -> AbsenceStatus.Excused
            "unexcused", "not_excused" -> AbsenceStatus.Unexcused
            "pending", "unmanaged", "unprocessed" -> AbsenceStatus.Unprocessed
            else -> null
        }
}

internal fun AbsenceDay.lessonsFor(filter: AbsenceStatus?): List<AbsenceLesson> =
    hours.orEmpty().filterNotNull().filter { filter == null || it.status == filter }.sortedBy { it.from }
