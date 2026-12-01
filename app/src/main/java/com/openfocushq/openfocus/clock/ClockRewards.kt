package com.openfocushq.openfocus.clock

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.core.Days
import com.openfocushq.openfocus.core.GameRules
import com.openfocushq.openfocus.data.db.HabitKind
import com.openfocushq.openfocus.data.repo.HabitRepository
import com.openfocushq.openfocus.game.EventTypes
import com.openfocushq.openfocus.game.GameEngine
import java.time.Instant
import java.time.ZoneId

/**
 * Where the clock meets the game: snoozing costs coins, getting up on the first ring and heading
 * to bed on time earn XP and coins, and a common timer linked to a habit checks it off.
 */
class ClockRewards(
    private val context: Context,
    private val clock: ClockManager,
    private val game: GameEngine,
    private val habits: HabitRepository,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    init {
        clock.onTimerFinished = { t -> t.habitId?.let { id -> scope.launch { timerDone(id, t.label) } } }
    }

    /**
     * Pays for and snoozes a ringing alarm. Returns false, changing nothing, if it has no snoozes
     * left or the hero can't afford it.
     */
    suspend fun snooze(alarmId: String): Boolean {
        val a = clock.alarm(alarmId) ?: return false
        if (!a.canSnooze) return false
        val price = clock.value.settings.snoozePrice(a)
        if (price > 0 && !game.spend(price, EventTypes.ALARM_SNOOZED, alarmId, context.getString(R.string.clock_snooze_paid, a.snoozeMinutes, price))) {
            return false
        }
        return clock.snooze(alarmId)
    }

    /** True if the hero has the coins for the next snooze of [r]. */
    suspend fun canAffordSnooze(r: Ringing): Boolean = r.snoozeCost <= 0 || game.profile().coins >= r.snoozeCost

    /**
     * Called when a ring is stopped without snoozing. An alarm stopped on its first ring, in the
     * morning, earns a small reward once a day.
     */
    suspend fun dismissed(r: Ringing) {
        if (r.kind != RingKind.ALARM) return
        val a = r.alarmId?.let { clock.alarm(it) } ?: return
        if (a.snoozeCount > 0) return
        val t = now()
        val hour = Instant.ofEpochMilli(t).atZone(zone()).hour
        val today = Days.today(zone())
        if (hour !in GameRules.WAKE_REWARD_HOURS || clock.value.lastWakeRewardDay == today) return
        clock.recordWakeReward(today)
        game.apply(
            EventTypes.WOKE_UP, a.id, xp = GameRules.WAKE_XP, coins = GameRules.WAKE_COINS,
            message = context.getString(R.string.clock_woke_up_reward, GameRules.WAKE_XP, GameRules.WAKE_COINS),
        )
    }

    /** "I'm heading to bed": rewarded once a night, from the reminder until an hour after bedtime. */
    suspend fun checkIn(): Boolean {
        val night = clock.checkInNight() ?: return false
        clock.recordCheckIn(night)
        game.apply(
            EventTypes.BEDTIME_CHECK_IN, null, xp = GameRules.BEDTIME_XP, coins = GameRules.BEDTIME_COINS,
            message = context.getString(R.string.clock_bedtime_reward, GameRules.BEDTIME_XP, GameRules.BEDTIME_COINS),
        )
        return true
    }

    /** A common timer linked to a habit ran out: count it towards that habit for today. */
    suspend fun timerDone(habitId: String, label: String) {
        val h = habits.get(habitId) ?: return
        // Only "build" habits; tapping a "break" habit would log a slip.
        if (h.kind != HabitKind.BUILD || h.archived) return
        habits.tap(habitId)
        game.notify(context.getString(R.string.clock_timer_habit_done, label.ifBlank { h.title }))
    }
}
