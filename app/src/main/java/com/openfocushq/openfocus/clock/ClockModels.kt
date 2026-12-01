package com.openfocushq.openfocus.clock

import com.openfocushq.openfocus.core.GameRules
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
    /** Habit to check off when this run finishes (from a common timer). */
    val habitId: String? = null,
) {
    val running: Boolean get() = endsAt != null
    val paused: Boolean get() = pausedRemainingMs != null
    val idle: Boolean get() = !running && !paused

    fun remaining(now: Long): Long = endsAt?.let { (it - now).coerceAtLeast(0) } ?: pausedRemainingMs ?: durationMs

    fun start(now: Long, duration: Long = durationMs, label: String = this.label, habitId: String? = null): TimerState {
        val d = duration.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        return TimerState(durationMs = d, endsAt = now + d, pausedRemainingMs = null, label = label, habitId = habitId)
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
    /** What the alarm is for; the predefined types keep a streak. */
    val type: AlarmType = AlarmType.REGULAR,
    /**
     * When the alarm was last set (created, edited or switched on). A ring less than
     * [Streaks.MIN_ARMED_MS] later doesn't count for streaks, so a test alarm can't farm them.
     */
    val armedAt: Long = 0,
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

/**
 * A nightly bedtime schedule. [days] are the ISO days on which the night *starts* (bedtime falls
 * on that day); the wake-up may be the next morning. The wake-up alarm itself is an ordinary
 * [Alarm] with id [ALARM_ID], kept in step by [BedtimeSchedule.wakeAlarm].
 */
data class Bedtime(
    val enabled: Boolean = false,
    val bedHour: Int = 23,
    val bedMinute: Int = 0,
    val wakeHour: Int = 7,
    val wakeMinute: Int = 0,
    val days: Set<Int> = AlarmSchedule.EVERY_DAY,
    /** Minutes before bedtime to remind; 0 = no reminder. */
    val reminderMinutes: Int = 30,
    val wakeAlarm: Boolean = true,
    /** Turn on Do Not Disturb (priority only) for the night. */
    val dnd: Boolean = false,
    /** Add a Shield schedule so distracting apps are blocked overnight. */
    val blockApps: Boolean = false,
) {
    val bedMinuteOfDay: Int get() = bedHour * 60 + bedMinute
    val wakeMinuteOfDay: Int get() = wakeHour * 60 + wakeMinute

    companion object {
        const val ALARM_ID = "bedtime_wake"
        val REMINDER_CHOICES = listOf(0, 15, 30, 45, 60)
    }
}

object BedtimeSchedule {
    /** Length of a night in minutes, 1..1440. */
    fun sleepMinutes(b: Bedtime): Int = ((b.wakeMinuteOfDay - b.bedMinuteOfDay + 1440) % 1440).let { if (it == 0) 1440 else it }

    /** Whether wake-up falls on the day after bedtime. */
    fun overnight(b: Bedtime): Boolean = b.wakeMinuteOfDay <= b.bedMinuteOfDay

    /** The days the wake-up alarm rings on. */
    fun wakeDays(b: Bedtime): Set<Int> = if (overnight(b)) b.days.map { it % 7 + 1 }.toSet() else b.days

    /** The wake-up alarm, keeping the user's sound/vibration/snooze choices from [current]. */
    fun wakeAlarm(b: Bedtime, current: Alarm?, now: Long = 0): Alarm {
        val base = current ?: Alarm(Bedtime.ALARM_ID, b.wakeHour, b.wakeMinute)
        val sameTime = base.hour == b.wakeHour && base.minute == b.wakeMinute && base.days == wakeDays(b)
        val enabled = b.enabled && b.wakeAlarm && b.days.isNotEmpty()
        return base.copy(
            hour = b.wakeHour, minute = b.wakeMinute, days = wakeDays(b),
            enabled = enabled, type = AlarmType.WAKE_UP,
            armedAt = if (current != null && sameTime && base.enabled == enabled) base.armedAt else now,
            deleteAfterRing = false,
            // A changed schedule cancels any skipped or snoozed ring.
            skipAt = base.skipAt.takeIf { sameTime }, snoozedUntil = base.snoozedUntil.takeIf { sameTime && b.enabled && b.wakeAlarm },
        )
    }

    /** Next bedtime strictly after [now], or null if the schedule is off. */
    fun nextBedtime(b: Bedtime, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? =
        if (!b.enabled || b.days.isEmpty()) null
        else AlarmSchedule.nextTrigger(Alarm("bed", b.bedHour, b.bedMinute, b.days), now, zone)

    /** Start and end of the night containing [now], or null if it isn't bedtime now. */
    fun currentNight(b: Bedtime, now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long>? {
        if (!b.enabled || b.days.isEmpty()) return null
        val nowZ = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val length = sleepMinutes(b) * 60_000L
        // The night could have started today or yesterday.
        for (back in 0..1) {
            val date = nowZ.toLocalDate().minusDays(back.toLong())
            if (date.dayOfWeek.value !in b.days) continue
            val start = date.atTime(b.bedHour, b.bedMinute).atZone(zone).toInstant().toEpochMilli()
            if (now in start until start + length) return start to start + length
        }
        return null
    }

    /** When the night that starts at [bedtime] ends. */
    fun endOf(b: Bedtime, bedtime: Long): Long = bedtime + sleepMinutes(b) * 60_000L

    /** The next time bedtime starts or ends after [now]: what the Do Not Disturb switch waits for. */
    fun nextBoundary(b: Bedtime, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? =
        currentNight(b, now, zone)?.second ?: nextBedtime(b, now, zone)

    /** Days as the Shield's bit mask (bit 0 = Monday). */
    fun daysMask(days: Set<Int>): Int = days.fold(0) { m, d -> m or (1 shl (d - 1)) }
}

/**
 * Predefined alarm types. Each tracked type keeps its own streak: getting through the alarm
 * extends it (and earns [xp]/[coins], once a day), while ignoring it breaks it. For types where
 * [snoozeBreaksStreak], snoozing breaks it too: "five more minutes" isn't getting up on time.
 * [hour]/[minute]/[days] are the defaults a new alarm of this type starts with.
 */
enum class AlarmType(
    val tracked: Boolean,
    val snoozeBreaksStreak: Boolean,
    val xp: Int,
    val coins: Int,
    val hour: Int,
    val minute: Int,
    val days: Set<Int>,
) {
    REGULAR(false, false, 0, 0, 7, 0, emptySet()),
    WAKE_UP(true, true, GameRules.WAKE_XP, GameRules.WAKE_COINS, 7, 0, AlarmSchedule.WEEKDAYS),
    SLEEP(true, true, GameRules.BEDTIME_XP, GameRules.BEDTIME_COINS, 22, 30, AlarmSchedule.EVERY_DAY),
    WORKOUT(true, false, 8, 2, 18, 0, setOf(1, 3, 5)),
    MEDICINE(true, false, 5, 1, 9, 0, AlarmSchedule.EVERY_DAY),
    ;

    companion object {
        val TRACKED get() = entries.filter { it.tracked }
    }
}

/** A streak for one alarm type: consecutive successes with no miss in between. */
data class StreakState(
    val current: Int = 0,
    val best: Int = 0,
    /** Epoch day (see [Streaks.dayFor]) of the last success / miss. */
    val lastSuccessDay: Long = Long.MIN_VALUE,
    val lastMissDay: Long = Long.MIN_VALUE,
) {
    fun doneOn(day: Long) = lastSuccessDay == day
}

object Streaks {
    const val MIN_ARMED_MS = 60 * 60_000L
    /** Streak lengths that earn a bonus. */
    val MILESTONES = listOf(3, 7, 14, 30, 60, 100, 200, 365)

    /**
     * The day a ring counts for. Going to sleep after midnight still counts for the evening before
     * (the day rolls over at 06:00); everything else uses the calendar day.
     */
    fun dayFor(type: AlarmType, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val shifted = if (type == AlarmType.SLEEP) now - 6 * 60 * 60_000L else now
        return Instant.ofEpochMilli(shifted).atZone(zone).toLocalDate().toEpochDay()
    }

    /** A success on [day]: counts once a day. Returns the new state and whether it was new. */
    fun success(s: StreakState, day: Long): Pair<StreakState, Boolean> {
        if (s.doneOn(day)) return s to false
        val current = s.current + 1
        return s.copy(current = current, best = maxOf(s.best, current), lastSuccessDay = day) to true
    }

    /** A miss on [day] resets the streak, unless that day was already a success. */
    fun miss(s: StreakState, day: Long): StreakState =
        if (s.doneOn(day)) s else s.copy(current = 0, lastMissDay = day)

    /** XP for a success with streak [streak]: the type's base plus a bonus that grows for ten days. */
    fun xpFor(type: AlarmType, streak: Int): Int = type.xp + 2 * (streak - 1).coerceIn(0, 10)

    /** Whether a ring at [ringAt] counts: the alarm must have been set at least an hour before. */
    fun counts(alarm: Alarm, ringAt: Long): Boolean = alarm.type.tracked && ringAt - alarm.armedAt >= MIN_ARMED_MS
}

/**
 * A saved "common timer", e.g. "Tea · 3:00". Tapping it starts the timer. With [habitId], finishing
 * the timer checks off that habit for today.
 */
data class TimerPreset(val id: String, val name: String, val durationMs: Long, val habitId: String? = null)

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
    /** Coins the first snooze of a ring costs; each further snooze costs this much more. 0 = free. */
    val snoozeCost: Int = 5,
) {
    /** Price of the next snooze of [alarm]. */
    fun snoozePrice(alarm: Alarm): Int = snoozeCost * (alarm.snoozeCount + 1)

    companion object {
        val SNOOZE_COST_CHOICES = listOf(0, 2, 5, 10, 20)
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
