package com.openfocushq.openfocus.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ClockModelsTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test fun stopwatchAccumulatesAcrossPausesAndRecordsLaps() {
        var s = StopwatchState().start(1_000)
        assertEquals(500, s.elapsed(1_500))
        s = s.lap(1_500).pause(2_000)
        assertEquals(1_000, s.elapsed(99_999)) // frozen while paused
        s = s.start(10_000).lap(10_700)
        assertEquals(listOf(500L, 1_700L), s.laps)
        assertEquals(listOf(500L, 1_200L), s.lapSplits())
        assertTrue(s.reset().idle)
    }

    @Test fun lapAndPauseDoNothingWhenStopped() {
        val s = StopwatchState()
        assertEquals(s, s.lap(5).pause(5))
    }

    @Test fun timerPausesResumesAndAddsMinutes() {
        var t = TimerState().start(0, 60_000)
        assertEquals(40_000, t.remaining(20_000))
        t = t.pause(20_000)
        assertTrue(t.paused)
        assertEquals(40_000, t.remaining(1_000_000))
        t = t.addMinute().resume(100_000)
        assertEquals(100_000 + 100_000L, t.endsAt)
        assertEquals(0, t.remaining(500_000))
        val idle = t.cancel()
        assertTrue(idle.idle)
        assertEquals(120_000, idle.durationMs) // kept for the next start
    }

    @Test fun oneOffAlarmRingsAtTheNextOccurrence() {
        val a = Alarm("a", 7, 30)
        assertEquals(at(2026, 12, 1, 7, 30), AlarmSchedule.nextTrigger(a, at(2026, 12, 1, 6, 0), zone))
        assertEquals(at(2026, 12, 2, 7, 30), AlarmSchedule.nextTrigger(a, at(2026, 12, 1, 7, 30), zone))
        assertNull(AlarmSchedule.nextTrigger(a.copy(enabled = false), 0, zone))
    }

    @Test fun repeatingAlarmSkipsDaysNotChosen() {
        // 2026-12-04 is a Friday; weekday alarm after Friday's slot rings on Monday.
        val a = Alarm("a", 7, 0, days = AlarmSchedule.WEEKDAYS)
        assertEquals(at(2026, 12, 7, 7, 0), AlarmSchedule.nextTrigger(a, at(2026, 12, 4, 8, 0), zone))
        // Same weekday next week when that's the only day and today's slot has passed.
        val monday = Alarm("b", 7, 0, days = setOf(1))
        assertEquals(at(2026, 12, 14, 7, 0), AlarmSchedule.nextTrigger(monday, at(2026, 12, 7, 7, 1), zone))
    }

    @Test fun alarmInADstGapStillRings() {
        // UK clocks jump 01:00 -> 02:00 on 2027-03-28; a 01:30 alarm rings at 02:30 local.
        val a = Alarm("a", 1, 30)
        val t = AlarmSchedule.nextTrigger(a, at(2027, 3, 28, 0, 0), zone)!!
        assertEquals(at(2027, 3, 28, 2, 30), t)
    }

    @Test fun snoozeWinsAndOneOffAlarmsTurnOffAfterRinging() {
        val now = at(2026, 12, 1, 7, 0)
        val a = AlarmSchedule.afterRing(Alarm("a", 7, 0), now)
        assertFalse(a.enabled)
        val snoozed = AlarmSchedule.snooze(a, now)
        assertEquals(now + 10 * 60_000L, AlarmSchedule.nextFire(snoozed, now, zone))
        assertNull(AlarmSchedule.nextFire(snoozed, now + 10 * 60_000L, zone))
        assertTrue(AlarmSchedule.afterRing(Alarm("r", 7, 0, days = AlarmSchedule.EVERY_DAY), now).enabled)
    }

    @Test fun snoozeUsesTheAlarmsIntervalAndStopsAfterItsLimit() {
        var a = Alarm("a", 7, 0, snoozeMinutes = 5, snoozeTimes = 2)
        a = AlarmSchedule.snooze(a, 0)
        assertEquals(5 * 60_000L, a.snoozedUntil)
        // A ring from the snooze keeps the count...
        a = AlarmSchedule.afterRing(a, 5 * 60_000L, fromSnooze = true)
        a = AlarmSchedule.snooze(a, 5 * 60_000L)
        assertEquals(2, a.snoozeCount)
        assertFalse(a.canSnooze)
        assertEquals(a, AlarmSchedule.snooze(a, 99))
        // ...and the next scheduled ring starts afresh.
        assertTrue(AlarmSchedule.afterRing(a, 0, fromSnooze = false).canSnooze)
        assertFalse(Alarm("b", 7, 0, snoozeMinutes = 0).canSnooze)
    }

    @Test fun skipNextSkipsOneOccurrenceOnly() {
        val now = at(2026, 12, 1, 6, 0) // Tuesday
        val a = Alarm("a", 7, 0, days = AlarmSchedule.EVERY_DAY)
        val skipped = AlarmSchedule.skipNext(a, now, zone)
        assertEquals(at(2026, 12, 1, 7, 0), skipped.skipAt)
        assertEquals(at(2026, 12, 2, 7, 0), AlarmSchedule.nextTrigger(skipped, now, zone))
        // Once past the skipped time, it's forgotten after the next ring.
        assertNull(AlarmSchedule.afterRing(skipped, at(2026, 12, 2, 7, 0)).skipAt)
        // Skipping a one-off alarm just switches it off.
        assertFalse(AlarmSchedule.skipNext(Alarm("b", 7, 0), now, zone).enabled)
    }

    @Test fun formatsDurations() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("5:07", formatDuration(307_000))
        assertEquals("1:00:01", formatDuration(3_601_000))
        assertEquals("0:01.25", formatDuration(1_250, hundredths = true))
    }
}

class BedtimeScheduleTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    // 2026-12-04 is a Friday.
    private val weeknights = Bedtime(enabled = true, bedHour = 23, bedMinute = 0, wakeHour = 7, wakeMinute = 0, days = setOf(1, 2, 3, 4, 7))

    @Test fun sleepLengthAndWakeDaysWrapPastMidnight() {
        assertEquals(8 * 60, BedtimeSchedule.sleepMinutes(weeknights))
        // Sunday-Thursday nights wake up Monday-Friday.
        assertEquals(setOf(1, 2, 3, 4, 5), BedtimeSchedule.wakeDays(weeknights))
        val nap = weeknights.copy(bedHour = 13, wakeHour = 14)
        assertEquals(60, BedtimeSchedule.sleepMinutes(nap))
        assertEquals(nap.days, BedtimeSchedule.wakeDays(nap))
    }

    @Test fun currentNightCoversTheEarlyMorning() {
        // Thursday night into Friday morning.
        assertEquals(at(2026, 12, 3, 23, 0) to at(2026, 12, 4, 7, 0), BedtimeSchedule.currentNight(weeknights, at(2026, 12, 4, 3, 0), zone))
        // Friday night isn't a bedtime night.
        assertNull(BedtimeSchedule.currentNight(weeknights, at(2026, 12, 4, 23, 30), zone))
        // Next bedtime after Friday evening is Sunday.
        assertEquals(at(2026, 12, 6, 23, 0), BedtimeSchedule.nextBedtime(weeknights, at(2026, 12, 4, 20, 0), zone))
        assertNull(BedtimeSchedule.nextBedtime(weeknights.copy(enabled = false), 0, zone))
    }

    @Test fun nextBoundaryIsTheEndOfTonightOrTheNextStart() {
        assertEquals(at(2026, 12, 4, 7, 0), BedtimeSchedule.nextBoundary(weeknights, at(2026, 12, 4, 3, 0), zone))
        assertEquals(at(2026, 12, 6, 23, 0), BedtimeSchedule.nextBoundary(weeknights, at(2026, 12, 4, 8, 0), zone))
    }

    @Test fun wakeAlarmFollowsTheScheduleButKeepsSoundChoices() {
        val custom = Alarm(Bedtime.ALARM_ID, 6, 0, ringtone = "content://x", vibrate = false, snoozeMinutes = 5)
        val a = BedtimeSchedule.wakeAlarm(weeknights, custom)
        assertEquals(7, a.hour)
        assertEquals(setOf(1, 2, 3, 4, 5), a.days)
        assertEquals("content://x", a.ringtone)
        assertFalse(a.vibrate)
        assertTrue(a.enabled)
        assertFalse(BedtimeSchedule.wakeAlarm(weeknights.copy(wakeAlarm = false), custom).enabled)
    }

    @Test fun daysMaskMatchesTheShield() {
        assertEquals(0b1000001, BedtimeSchedule.daysMask(setOf(1, 7)))
    }

    @Test fun snoozePriceRisesWithEachSnooze() {
        val s = ClockSettings(snoozeCost = 5)
        assertEquals(5, s.snoozePrice(Alarm("a", 7, 0)))
        assertEquals(15, s.snoozePrice(Alarm("a", 7, 0, snoozeCount = 2)))
        assertEquals(0, ClockSettings(snoozeCost = 0).snoozePrice(Alarm("a", 7, 0, snoozeCount = 2)))
    }

    @Test fun bedtimeWakeAlarmIsAWakeUpAlarm() {
        assertEquals(AlarmType.WAKE_UP, BedtimeSchedule.wakeAlarm(weeknights, null, 5).type)
        assertEquals(5L, BedtimeSchedule.wakeAlarm(weeknights, null, 5).armedAt)
        // Unchanged schedule keeps its armed time; a new wake-up time re-arms it.
        val a = BedtimeSchedule.wakeAlarm(weeknights, null, 5)
        assertEquals(5L, BedtimeSchedule.wakeAlarm(weeknights, a, 99).armedAt)
        assertEquals(99L, BedtimeSchedule.wakeAlarm(weeknights.copy(wakeHour = 8), a, 99).armedAt)
    }
}

class StreaksTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test fun successCountsOnceADayAndMissResets() {
        var s = StreakState()
        s = Streaks.success(s, 10).first
        assertFalse(Streaks.success(s, 10).second)
        s = Streaks.success(s, 11).first
        assertEquals(2, s.current)
        // A miss later on a day that was already a success changes nothing.
        assertEquals(s, Streaks.miss(s, 11))
        s = Streaks.miss(s, 12)
        assertEquals(0, s.current)
        assertEquals(2, s.best)
    }

    @Test fun goingToBedAfterMidnightCountsForTheEveningBefore() {
        val evening = Streaks.dayFor(AlarmType.SLEEP, at(2026, 12, 1, 23, 0), zone)
        assertEquals(evening, Streaks.dayFor(AlarmType.SLEEP, at(2026, 12, 2, 1, 30), zone))
        assertEquals(evening + 1, Streaks.dayFor(AlarmType.WAKE_UP, at(2026, 12, 2, 1, 30), zone))
    }

    @Test fun xpGrowsWithTheStreakForTenDays() {
        assertEquals(AlarmType.WAKE_UP.xp, Streaks.xpFor(AlarmType.WAKE_UP, 1))
        assertEquals(AlarmType.WAKE_UP.xp + 20, Streaks.xpFor(AlarmType.WAKE_UP, 11))
        assertEquals(AlarmType.WAKE_UP.xp + 20, Streaks.xpFor(AlarmType.WAKE_UP, 50))
    }

    @Test fun onlyTrackedAlarmsSetAnHourAgoCount() {
        val a = Alarm("a", 7, 0, type = AlarmType.WAKE_UP, armedAt = 0)
        assertTrue(Streaks.counts(a, Streaks.MIN_ARMED_MS))
        assertFalse(Streaks.counts(a, Streaks.MIN_ARMED_MS - 1))
        assertFalse(Streaks.counts(a.copy(type = AlarmType.REGULAR), Long.MAX_VALUE))
    }
}
