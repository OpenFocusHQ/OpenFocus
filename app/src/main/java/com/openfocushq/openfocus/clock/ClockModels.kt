package com.openfocushq.openfocus.clock

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Plain state for the clock tools (stopwatch, timer, alarms). Everything is wall-clock millis so it
 * survives process death and reboots, the same way focus sessions do. No Android types here, so the
 * rules are easy to unit test.
 */

/** A stopwatch. [laps] holds the total elapsed time at each lap press, oldest first. */
data class StopwatchState(
    val running: Boolean = false,
    val startedAt: Long = 0,
    val accumulatedMs: Long = 0,
    val laps: List<Long> = emptyList(),
) {
    val idle: Boolean get() = !running && accumulatedMs == 0L

    fun elapsed(now: Long): Long = accumulatedMs + if (running) (now - startedAt).coerceAtLeast(0) else 0

    fun start(now: Long) = if (running) this else copy(running = true, startedAt = now)

    fun pause(now: Long) = if (!running) this else copy(running = false, startedAt = 0, accumulatedMs = elapsed(now))

    fun lap(now: Long) = if (!running) this else copy(laps = laps + elapsed(now))

    fun reset() = StopwatchState()

    /** Length of each lap (not the running total), oldest first. */
    fun lapSplits(): List<Long> = laps.mapIndexed { i, t -> t - (if (i == 0) 0 else laps[i - 1]) }
}

/**
 * A countdown timer. Exactly one of three states: idle (both null), running ([endsAt] set) or
 * paused ([pausedRemainingMs] set). [durationMs] is what the timer was set to, kept for "restart".
 */
data class TimerState(
    val durationMs: Long = DEFAULT_DURATION_MS,
    val endsAt: Long? = null,
    val pausedRemainingMs: Long? = null,
    val label: String = "",
) {
    val running: Boolean get() = endsAt != null
    val paused: Boolean get() = pausedRemainingMs != null
    val idle: Boolean get() = !running && !paused

    fun remaining(now: Long): Long = endsAt?.let { (it - now).coerceAtLeast(0) } ?: pausedRemainingMs ?: durationMs

    fun start(now: Long, duration: Long = durationMs, label: String = this.label): TimerState {
        val d = duration.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        return TimerState(durationMs = d, endsAt = now + d, pausedRemainingMs = null, label = label)
    }

    fun pause(now: Long) = if (endsAt == null) this else copy(endsAt = null, pausedRemainingMs = remaining(now))

    fun resume(now: Long) = pausedRemainingMs?.let { copy(endsAt = now + it, pausedRemainingMs = null) } ?: this

    /** Adds a minute to whatever is showing: the countdown when running or paused, the setting when idle. */
    fun addMinute() = when {
        endsAt != null -> copy(endsAt = endsAt + 60_000, durationMs = durationMs + 60_000)
        pausedRemainingMs != null -> copy(pausedRemainingMs = pausedRemainingMs + 60_000, durationMs = durationMs + 60_000)
        else -> copy(durationMs = (durationMs + 60_000).coerceAtMost(MAX_DURATION_MS))
    }

    /** Back to idle, keeping the duration so the same timer can be started again. */
    fun cancel() = copy(endsAt = null, pausedRemainingMs = null)

    companion object {
        const val DEFAULT_DURATION_MS = 5 * 60_000L
        const val MIN_DURATION_MS = 1_000L
        const val MAX_DURATION_MS = 24 * 60 * 60_000L - 1_000
    }
}

/**
 * An alarm at [hour]:[minute] local time. [days] holds ISO day-of-week numbers (1 = Monday ...
 * 7 = Sunday); empty means "once", and a one-off alarm switches itself off after ringing.
 * [snoozedUntil] is a pending snooze, which rings even if the alarm has since been switched off.
 */
data class Alarm(
    val id: String,
    val hour: Int,
    val minute: Int,
    val days: Set<Int> = emptySet(),
    val label: String = "",
    val enabled: Boolean = true,
    val snoozedUntil: Long? = null,
) {
    val repeats: Boolean get() = days.isNotEmpty()
    val minuteOfDay: Int get() = hour * 60 + minute
}

object AlarmSchedule {
    const val SNOOZE_MS = 10 * 60_000L

    /** The next time the alarm's own schedule (ignoring snooze) rings strictly after [now], or null if it's off. */
    fun nextTrigger(alarm: Alarm, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!alarm.enabled) return null
        val nowZ = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val time = LocalTime.of(alarm.hour, alarm.minute)
        // 8 days covers "same weekday next week" when today's slot has already passed.
        for (i in 0..7) {
            val date = nowZ.toLocalDate().plusDays(i.toLong())
            if (alarm.repeats && date.dayOfWeek.value !in alarm.days) continue
            // atZone resolves DST gaps by moving forward, so a 02:30 alarm still rings on the spring-forward day.
            val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
            if (at > now) return at
        }
        return null
    }

    /** When the alarm should next ring: a pending snooze wins, otherwise its schedule. */
    fun nextFire(alarm: Alarm, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val snooze = alarm.snoozedUntil?.takeIf { it > now }
        val scheduled = nextTrigger(alarm, now, zone)
        return listOfNotNull(snooze, scheduled).minOrNull()
    }

    /** The state an alarm moves to once it has rung at [now]. */
    fun afterRing(alarm: Alarm): Alarm =
        alarm.copy(snoozedUntil = null, enabled = alarm.enabled && alarm.repeats)

    fun snooze(alarm: Alarm, now: Long): Alarm = alarm.copy(snoozedUntil = now + SNOOZE_MS)

    /** Weekdays and weekend as ISO day numbers, for quick presets. */
    val WEEKDAYS: Set<Int> = (DayOfWeek.MONDAY.value..DayOfWeek.FRIDAY.value).toSet()
    val WEEKEND: Set<Int> = setOf(DayOfWeek.SATURDAY.value, DayOfWeek.SUNDAY.value)
    val EVERY_DAY: Set<Int> = (1..7).toSet()
}

/** "1:02:03" or "2:03"; with [hundredths], "2:03.45". */
fun formatDuration(ms: Long, hundredths: Boolean = false): String {
    val total = ms.coerceAtLeast(0)
    val h = total / 3_600_000
    val m = total / 60_000 % 60
    val s = total / 1_000 % 60
    val base = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    return if (hundredths) base + ".%02d".format(total / 10 % 100) else base
}
