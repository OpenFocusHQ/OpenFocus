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
        val a = AlarmSchedule.afterRing(Alarm("a", 7, 0))
        assertFalse(a.enabled)
        val snoozed = AlarmSchedule.snooze(a, now)
        assertEquals(now + AlarmSchedule.SNOOZE_MS, AlarmSchedule.nextFire(snoozed, now, zone))
        assertNull(AlarmSchedule.nextFire(snoozed, now + AlarmSchedule.SNOOZE_MS, zone))
        assertTrue(AlarmSchedule.afterRing(Alarm("r", 7, 0, days = AlarmSchedule.EVERY_DAY)).enabled)
    }

    @Test fun formatsDurations() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("5:07", formatDuration(307_000))
        assertEquals("1:00:01", formatDuration(3_601_000))
        assertEquals("0:01.25", formatDuration(1_250, hundredths = true))
    }
}
