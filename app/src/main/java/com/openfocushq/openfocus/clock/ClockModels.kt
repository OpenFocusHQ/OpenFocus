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
 * 7 = Sunday); empty means "once", and a one-off alarm switches itself off after ringing (or is
 * deleted, with [deleteAfterRing]). [snoozedUntil] is a pending snooze, which rings even if the
 * alarm has since been switched off. [skipAt] is one upcoming occurrence the user chose to skip.
 */
data class Alarm(
    val id: String,
    val hour: Int,
    val minute: Int,
    val days: Set<Int> = emptySet(),
    val label: String = "",
    val enabled: Boolean = true,
    val snoozedUntil: Long? = null,
    /** Sound URI; null = the clock's default alarm sound, [SILENT] = no sound. */
    val ringtone: String? = null,
    val ringtoneName: String = "",
    val vibrate: Boolean = true,
    /** Minutes per snooze; 0 turns snooze off. */
    val snoozeMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    /** How many times in a row it may be snoozed. */
    val snoozeTimes: Int = DEFAULT_SNOOZE_TIMES,
    /** Snoozes used since it last rang on schedule. */
    val snoozeCount: Int = 0,
    val deleteAfterRing: Boolean = false,
    val skipAt: Long? = null,
) {
    val repeats: Boolean get() = days.isNotEmpty()
    val minuteOfDay: Int get() = hour * 60 + minute
    val canSnooze: Boolean get() = snoozeMinutes > 0 && snoozeCount < snoozeTimes

    companion object {
        const val SILENT = "silent"
        const val DEFAULT_SNOOZE_MINUTES = 10
        const val DEFAULT_SNOOZE_TIMES = 3
        val SNOOZE_MINUTE_CHOICES = listOf(0, 5, 10, 15, 20, 25, 30)
        val SNOOZE_TIMES_CHOICES = listOf(1, 2, 3, 5, 10)
    }
}

object AlarmSchedule {
    /** The next time the alarm's own schedule (ignoring snooze) rings strictly after [now], or null if it's off. */
    fun nextTrigger(alarm: Alarm, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!alarm.enabled) return null
        val nowZ = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val time = LocalTime.of(alarm.hour, alarm.minute)
        // 15 days covers "same weekday next week", even when that occurrence is skipped.
        for (i in 0..14) {
            val date = nowZ.toLocalDate().plusDays(i.toLong())
            if (alarm.repeats && date.dayOfWeek.value !in alarm.days) continue
            // atZone resolves DST gaps by moving forward, so a 02:30 alarm still rings on the spring-forward day.
            val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
            if (at > now && at != alarm.skipAt) return at
        }
        return null
    }

    /** When the alarm should next ring: a pending snooze wins, otherwise its schedule. */
    fun nextFire(alarm: Alarm, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val snooze = alarm.snoozedUntil?.takeIf { it > now }
        val scheduled = nextTrigger(alarm, now, zone)
        return listOfNotNull(snooze, scheduled).minOrNull()
    }

    /**
     * The state an alarm moves to once it rings at [now]. A ring from a snooze keeps counting
     * snoozes; a scheduled ring starts afresh.
     */
    fun afterRing(alarm: Alarm, now: Long = 0, fromSnooze: Boolean = false): Alarm = alarm.copy(
        snoozedUntil = null,
        enabled = alarm.enabled && alarm.repeats,
        snoozeCount = if (fromSnooze) alarm.snoozeCount else 0,
        skipAt = alarm.skipAt?.takeIf { it > now },
    )

    /** Snoozes for the alarm's interval, or returns it unchanged if it can't be snoozed any more. */
    fun snooze(alarm: Alarm, now: Long): Alarm =
        if (!alarm.canSnooze) alarm
        else alarm.copy(snoozedUntil = now + alarm.snoozeMinutes * 60_000L, snoozeCount = alarm.snoozeCount + 1)

    /** Skips the next scheduled ring of a repeating alarm (a one-off alarm is simply switched off). */
    fun skipNext(alarm: Alarm, now: Long, zone: ZoneId = ZoneId.systemDefault()): Alarm {
        if (!alarm.repeats) return alarm.copy(enabled = false, snoozedUntil = null)
        val next = nextTrigger(alarm.copy(skipAt = null), now, zone) ?: return alarm
        return alarm.copy(skipAt = next, snoozedUntil = null)
    }

    /** Weekdays and weekend as ISO day numbers, for quick presets. */
    val WEEKDAYS: Set<Int> = (DayOfWeek.MONDAY.value..DayOfWeek.FRIDAY.value).toSet()
    val WEEKEND: Set<Int> = setOf(DayOfWeek.SATURDAY.value, DayOfWeek.SUNDAY.value)
    val EVERY_DAY: Set<Int> = (1..7).toSet()
}

/** A saved "common timer", e.g. "Tea · 3:00". Tapping it starts the timer. */
data class TimerPreset(val id: String, val name: String, val durationMs: Long)

/** What the volume buttons do while an alarm rings. */
enum class VolumeButtonAction { VOLUME, SNOOZE, DISMISS }

/** App-wide clock settings. */
data class ClockSettings(
    /** How long an alarm rings before it snoozes (if it can) or stops by itself. */
    val ringMinutes: Int = 5,
    val volumeButtons: VolumeButtonAction = VolumeButtonAction.VOLUME,
    /** Start quietly and get louder over [RAMP_MS]. */
    val gradualVolume: Boolean = false,
    /** Show a notification shortly before an alarm, with a button to skip it. */
    val upcomingNotice: Boolean = true,
    /** Sound for new alarms; null = the phone's default alarm sound. */
    val defaultRingtone: String? = null,
    val defaultRingtoneName: String = "",
    val timerRingtone: String? = null,
    val timerRingtoneName: String = "",
    val timerVibrate: Boolean = true,
) {
    companion object {
        val RING_MINUTE_CHOICES = listOf(1, 5, 10, 15, 20, 30)
        const val RAMP_MS = 30_000L
        const val UPCOMING_MS = 60 * 60_000L
    }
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
