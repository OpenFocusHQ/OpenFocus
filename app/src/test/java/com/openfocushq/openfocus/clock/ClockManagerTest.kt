package com.openfocushq.openfocus.clock

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
class ClockManagerTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private var now = 1_800_000_000_000L
    private lateinit var clock: ClockManager
    private val alarms get() = shadowOf(ctx.getSystemService(AlarmManager::class.java))

    @Before fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ctx.getSharedPreferences("openfocus_clock", Context.MODE_PRIVATE).edit().clear().commit()
        clock = ClockManager(ctx, ClockStore(ctx)) { now }
        alarms.scheduledAlarms.toList().forEach { a -> a.operation?.let { ctx.getSystemService(AlarmManager::class.java).cancel(it) } }
    }

    @Test fun timerIsScheduledAndRingsOnce() {
        clock.timerStart(60_000, "Tea")
        assertEquals(now + 60_000, alarms.nextScheduledAlarm!!.triggerAtTime)
        now += 60_000
        clock.onTimerFired()
        assertTrue(clock.value.timer.idle)
        assertEquals("Tea", clock.value.timer.label)
        // A late duplicate fire is ignored rather than ringing twice.
        clock.onTimerFired()
        assertTrue(clock.value.timer.idle)
    }

    @Test fun pausingATimerCancelsItsAlarm() {
        clock.timerStart(60_000)
        clock.timerPause()
        assertNull(alarms.nextScheduledAlarm)
        now += 10_000
        clock.timerResume()
        assertEquals(now + 60_000, alarms.nextScheduledAlarm!!.triggerAtTime)
    }

    @Test fun earlyTimerFireWaitsForTheRealEnd() {
        clock.timerStart(60_000)
        now += 10_000
        clock.onTimerFired()
        assertTrue(clock.value.timer.running)
    }

    @Test fun alarmsAreScheduledSavedAndRemoved() {
        val a = clock.newAlarm(7, 0).copy(days = AlarmSchedule.EVERY_DAY)
        clock.saveAlarm(a)
        assertEquals(AlarmSchedule.nextFire(a, now), alarms.nextScheduledAlarm!!.triggerAtTime)
        // Survives a restart.
        assertEquals(listOf(a), ClockStore(ctx).value.alarms)
        clock.deleteAlarm(a.id)
        assertNull(alarms.nextScheduledAlarm)
        assertTrue(clock.value.alarms.isEmpty())
    }

    @Test fun oneOffAlarmTurnsOffAfterRingingButSnoozeStillRings() {
        val a = clock.newAlarm(7, 0)
        clock.saveAlarm(a)
        clock.onAlarmFired(a.id)
        assertFalse(clock.value.alarms.single().enabled)
        assertNull(alarms.nextScheduledAlarm)
        clock.snooze(a.id)
        assertEquals(now + AlarmSchedule.SNOOZE_MS, alarms.nextScheduledAlarm!!.triggerAtTime)
        assertNotNull(clock.nextAlarm())
        // Switching it off drops the snooze too.
        clock.setAlarmEnabled(a.id, false)
        assertNull(alarms.nextScheduledAlarm)
    }

    @Test fun fallsBackToInexactAlarmsWithoutPermission() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        clock.timerStart(60_000)
        val scheduled = alarms.nextScheduledAlarm!!
        assertEquals(now + 60_000, scheduled.triggerAtTime)
        assertNull(scheduled.alarmClockInfo)
    }
}
