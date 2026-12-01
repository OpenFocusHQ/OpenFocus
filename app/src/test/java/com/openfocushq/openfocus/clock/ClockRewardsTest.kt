package com.openfocushq.openfocus.clock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.openfocushq.openfocus.OpenFocusApp
import com.openfocushq.openfocus.core.GameRules
import com.openfocushq.openfocus.data.db.HabitEntity
import com.openfocushq.openfocus.data.repo.BlockRepository
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class ClockRewardsTest {
    private val app = ApplicationProvider.getApplicationContext<OpenFocusApp>()
    private val c get() = app.container
    private val zone = ZoneId.systemDefault()
    // 07:00 on a Tuesday morning.
    private var now = LocalDateTime.of(2026, 12, 1, 7, 0).atZone(zone).toInstant().toEpochMilli()
    private lateinit var clock: ClockManager
    private lateinit var rewards: ClockRewards

    @Before fun setUp() {
        app.getSharedPreferences("openfocus_clock", Context.MODE_PRIVATE).edit().clear().commit()
        clock = ClockManager(app, ClockStore(app)) { now }
        rewards = ClockRewards(app, clock, c.game, c.habits, CoroutineScope(Dispatchers.Unconfined), { now }, { zone })
    }

    private fun coins() = runBlocking { c.game.profile().coins }
    private fun xp() = runBlocking { c.game.profile().totalXp }

    private fun ringingAlarm(): Alarm {
        val a = clock.newAlarm(7, 0).copy(days = AlarmSchedule.EVERY_DAY)
        clock.saveAlarm(a)
        clock.onAlarmFired(a.id)
        return clock.alarm(a.id)!!
    }

    @Test fun snoozingCostsCoinsAndIsRefusedWhenBroke() = runBlocking {
        c.game.updateProfile { it.copy(coins = 7) }
        val a = ringingAlarm()
        assertTrue(rewards.snooze(a.id))
        assertEquals(2, coins()) // 5 coins for the first snooze
        assertEquals(1, clock.alarm(a.id)!!.snoozeCount)
        // The second costs 10, which we can't afford: nothing changes.
        now += a.snoozeMinutes * 60_000L
        clock.onAlarmFired(a.id)
        assertFalse(rewards.snooze(a.id))
        assertEquals(2, coins())
        assertNull(clock.alarm(a.id)!!.snoozedUntil)
    }

    @Test fun freeSnoozeWhenTheCostIsZero() = runBlocking {
        clock.updateSettings { it.copy(snoozeCost = 0) }
        c.game.updateProfile { it.copy(coins = 0) }
        assertTrue(rewards.snooze(ringingAlarm().id))
    }

    @Test fun gettingUpOnTheFirstRingIsRewardedOnceADay() = runBlocking {
        val a = ringingAlarm()
        val xp0 = xp(); val coins0 = coins()
        rewards.dismissed(Ringing(RingKind.ALARM, a.id, ""))
        assertEquals(xp0 + GameRules.WAKE_XP, xp())
        assertEquals(coins0 + GameRules.WAKE_COINS, coins())
        // A second alarm the same morning earns nothing more.
        rewards.dismissed(Ringing(RingKind.ALARM, ringingAlarm().id, ""))
        assertEquals(xp0 + GameRules.WAKE_XP, xp())
    }

    @Test fun noWakeRewardAfterSnoozingOrInTheEvening() = runBlocking {
        c.game.updateProfile { it.copy(coins = 100) }
        val a = ringingAlarm()
        rewards.snooze(a.id)
        val xp0 = xp()
        rewards.dismissed(Ringing(RingKind.ALARM, a.id, ""))
        assertEquals(xp0, xp())
        now = LocalDateTime.of(2026, 12, 2, 21, 0).atZone(zone).toInstant().toEpochMilli()
        rewards.dismissed(Ringing(RingKind.ALARM, ringingAlarm().id, ""))
        assertEquals(xp0, xp())
    }

    @Test fun bedtimeCheckInWorksOncePerNightInsideTheWindow() = runBlocking {
        clock.updateBedtime { it.copy(enabled = true, bedHour = 23, bedMinute = 0, reminderMinutes = 30) }
        now = LocalDateTime.of(2026, 12, 1, 20, 0).atZone(zone).toInstant().toEpochMilli()
        assertFalse(rewards.checkIn()) // too early
        now = LocalDateTime.of(2026, 12, 1, 22, 45).atZone(zone).toInstant().toEpochMilli()
        val xp0 = xp()
        assertTrue(rewards.checkIn())
        assertEquals(xp0 + GameRules.BEDTIME_XP, xp())
        assertFalse(rewards.checkIn()) // already checked in tonight
        now = LocalDateTime.of(2026, 12, 2, 23, 30).atZone(zone).toInstant().toEpochMilli()
        assertTrue(rewards.checkIn()) // next night, a little late is fine
    }

    @Test fun timerLinkedToAHabitChecksItOff() = runBlocking {
        val h = HabitEntity(ownerId = "", title = "Plank")
        c.habits.save(h)
        clock.startPreset(TimerPreset("p", "Plank", 60_000, habitId = h.id))
        now += 60_000
        clock.onTimerFired()
        val state = c.habits.observeState(h.id).first()!!
        assertEquals(1, state.todayCount)
    }

    @Test fun bedtimeBlockingAddsAShieldSchedule() = runBlocking {
        c.blocks.syncBedtime(Bedtime(enabled = true, blockApps = true, days = setOf(5, 6)))
        val s = c.blocks.schedules.first().single { it.id == BlockRepository.BEDTIME_SCHEDULE_ID }
        assertEquals(23 * 60, s.startMinute)
        assertEquals(7 * 60, s.endMinute)
        assertEquals(0b0110000, s.daysMask)
        c.blocks.syncBedtime(Bedtime(enabled = true, blockApps = false))
        assertTrue(c.blocks.schedules.first().none { it.id == BlockRepository.BEDTIME_SCHEDULE_ID })
    }
}
