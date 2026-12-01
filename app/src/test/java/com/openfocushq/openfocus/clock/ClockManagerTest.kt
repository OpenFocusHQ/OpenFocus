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
        val ring = alarms.scheduledAlarms.single { it.alarmClockInfo != null }
        assertEquals(AlarmSchedule.nextFire(a, now), ring.triggerAtTime)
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
        assertEquals(now + a.snoozeMinutes * 60_000L, alarms.nextScheduledAlarm!!.triggerAtTime)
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

    @Test fun batchDeleteRemovesOnlyTheSelectedAlarms() {
        val keep = clock.newAlarm(6, 0)
        val gone = listOf(clock.newAlarm(7, 0), clock.newAlarm(8, 0).copy(days = AlarmSchedule.WEEKDAYS))
        (gone + keep).forEach { clock.saveAlarm(it) }
        clock.deleteAlarms(gone.map { it.id }.toSet())
        assertEquals(listOf(keep.id), clock.value.alarms.map { it.id })
        assertEquals(listOf(keep.id), ClockStore(ctx).value.alarms.map { it.id })
        // Only the kept alarm's ring (plus its upcoming notice) is still scheduled.
        val ring = alarms.scheduledAlarms.filter { it.alarmClockInfo != null }
        assertEquals(listOf(AlarmSchedule.nextFire(keep, now)), ring.map { it.triggerAtTime })
    }

    @Test fun deleteAfterRingingRemovesAOneOffAlarmOnDismiss() {
        val a = clock.newAlarm(7, 0).copy(deleteAfterRing = true)
        clock.saveAlarm(a)
        clock.onAlarmFired(a.id)
        clock.onRingDismissed(Ringing(RingKind.ALARM, a.id, ""))
        assertTrue(clock.value.alarms.isEmpty())
    }

    @Test fun snoozeIsRefusedOnceTheLimitIsReached() {
        val a = clock.newAlarm(7, 0).copy(days = AlarmSchedule.EVERY_DAY, snoozeTimes = 1)
        clock.saveAlarm(a)
        clock.onAlarmFired(a.id)
        assertTrue(clock.snooze(a.id))
        now += a.snoozeMinutes * 60_000L
        clock.onAlarmFired(a.id)
        assertFalse(clock.snooze(a.id))
        clock.onRingDismissed(Ringing(RingKind.ALARM, a.id, ""))
        assertEquals(0, clock.alarm(a.id)!!.snoozeCount)
    }

    @Test fun alarmOptionsPresetsAndSettingsSurviveARestart() {
        val a = clock.newAlarm(7, 15).copy(
            days = setOf(1, 3), label = "Run", ringtone = "content://media/x/1", ringtoneName = "Birds",
            vibrate = false, snoozeMinutes = 15, snoozeTimes = 5, deleteAfterRing = true,
        )
        clock.saveAlarm(a)
        clock.skipNext(a.id)
        val p = clock.newPreset("Eggs", 7 * 60_000L)
        clock.savePreset(p)
        clock.deletePreset(ClockState.DEFAULT_PRESETS.first().id)
        clock.updateSettings { it.copy(ringMinutes = 15, volumeButtons = VolumeButtonAction.SNOOZE, gradualVolume = true, timerVibrate = false) }

        val fresh = ClockStore(ctx).value
        assertEquals(clock.alarm(a.id), fresh.alarms.single())
        assertNotNull(fresh.alarms.single().skipAt)
        assertEquals(ClockState.DEFAULT_PRESETS.drop(1) + p, fresh.presets)
        assertEquals(15, fresh.settings.ringMinutes)
        assertEquals(VolumeButtonAction.SNOOZE, fresh.settings.volumeButtons)
        assertTrue(fresh.settings.gradualVolume)
        assertFalse(fresh.settings.timerVibrate)
    }

    @Test fun newAlarmsUseTheDefaultSound() {
        clock.updateSettings { it.copy(defaultRingtone = Alarm.SILENT) }
        assertEquals(Alarm.SILENT, clock.newAlarm(7, 0).ringtone)
    }

    @Test fun upcomingNoticeIsScheduledAnHourAhead() {
        val a = clock.newAlarm(7, 0).copy(days = AlarmSchedule.EVERY_DAY)
        clock.saveAlarm(a)
        val ring = AlarmSchedule.nextFire(a, now)!!
        val times = alarms.scheduledAlarms.map { it.triggerAtTime }.toSet()
        // Unless the alarm is within the hour, when the notice is posted straight away instead.
        if (ring - now > ClockSettings.UPCOMING_MS) assertTrue(ring - ClockSettings.UPCOMING_MS in times)
        clock.updateSettings { it.copy(upcomingNotice = false) }
        assertEquals(setOf(ring), alarms.scheduledAlarms.map { it.triggerAtTime }.toSet())
    }
}
