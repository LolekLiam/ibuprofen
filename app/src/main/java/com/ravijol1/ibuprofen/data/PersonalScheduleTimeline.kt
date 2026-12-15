package com.ravijol1.ibuprofen.data

import java.time.LocalTime

internal val MobileEvent.isAllDay: Boolean
    get() = from == "00:00" && to == "23:59"

internal sealed interface PersonalScheduleEntry {
    val startTime: LocalTime

    data class Lesson(val cell: PeriodCell.WithLessons) : PersonalScheduleEntry {
        override val startTime: LocalTime get() = cell.timeRange.start
    }
    data class Event(val event: MobileEvent) : PersonalScheduleEntry {
        // Missing/unrecognised event times should not crash the entire schedule.
        override val startTime: LocalTime get() = runCatching { LocalTime.parse(event.from) }.getOrDefault(LocalTime.MAX)
    }
}

/** All-day entries precede the day's timeline; timed events and lessons share start-time order. */
internal fun personalScheduleTimeline(day: TimetableDay, events: List<MobileEvent>): List<PersonalScheduleEntry> {
    val entries = day.lessonsByPeriod.filterIsInstance<PeriodCell.WithLessons>().map { PersonalScheduleEntry.Lesson(it) } +
        events.filter { it.date == day.date.toString() }.map { PersonalScheduleEntry.Event(it) }
    return entries.sortedWith(compareBy<PersonalScheduleEntry>(
        { if (it is PersonalScheduleEntry.Event && it.event.isAllDay) 0 else 1 },
        { if (it is PersonalScheduleEntry.Lesson && it.startTime == it.endTime) LocalTime.MAX else it.startTime },
        { if (it is PersonalScheduleEntry.Event) 0 else 1 }
    ))
}

internal val PersonalScheduleEntry.endTime: LocalTime?
    get() = when (this) {
        is PersonalScheduleEntry.Lesson -> cell.timeRange.endInclusive
        is PersonalScheduleEntry.Event -> runCatching { LocalTime.parse(event.to) }.getOrNull()?.let {
            if (it == LocalTime.MIDNIGHT && startTime > it) LocalTime.MAX else it
        }
    }

internal val PersonalScheduleEntry.scheduled: Boolean
    get() = when (this) {
        is PersonalScheduleEntry.Lesson -> cell.lessons.any { !it.isCancelled }
        is PersonalScheduleEntry.Event -> !event.isCancelled && !event.isAllDay
    } && startTime < (endTime ?: LocalTime.MIN)

internal data class ScheduleFocus(val index: Int, val active: Boolean, val minutes: Int)

/** Prefer a lesson over a longer school event covering the same period. */
internal fun scheduleFocus(entries: List<PersonalScheduleEntry>, now: LocalTime): ScheduleFocus? {
    val candidates = entries.indices.filter { entries[it].scheduled && now < entries[it].endTime!! }
    val index = candidates.minWithOrNull(compareBy(
        { entries[it].startTime > now },
        { if (entries[it].startTime > now) entries[it].startTime else LocalTime.MIN },
        { entries[it] is PersonalScheduleEntry.Event }
    )) ?: return null
    val entry = entries[index]
    val active = now >= entry.startTime
    val target = if (active) entry.endTime!! else entry.startTime
    return ScheduleFocus(index, active, (target.toSecondOfDay() - now.toSecondOfDay() + 59) / 60)
}
