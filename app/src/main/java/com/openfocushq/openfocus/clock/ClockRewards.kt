package com.openfocushq.openfocus.clock

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.data.db.HabitKind
import com.openfocushq.openfocus.data.repo.HabitRepository
import com.openfocushq.openfocus.game.EventTypes
import com.openfocushq.openfocus.game.GameEngine
import java.time.ZoneId

/**
 * Where the clock meets the game:
 * - snoozing costs coins;
 * - each predefined alarm type (wake up, go to sleep, workout, medicine) keeps a streak. Getting
 *   through the alarm extends it and earns XP and coins once a day, with bonuses as it grows;
 *   ignoring it (or, for wake up and go to sleep, snoozing) breaks it;
 * - the bedtime check-in counts as "go to sleep";
 * - a common timer linked to a habit checks it off.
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
     * left or the hero can't afford it. Snoozing a wake-up or go-to-sleep alarm breaks its streak.
     */
    suspend fun snooze(alarmId: String): Boolean {
        val a = clock.alarm(alarmId) ?: return false
        if (!a.canSnooze) return false
        val price = clock.value.settings.snoozePrice(a)
        if (price > 0 && !game.spend(price, EventTypes.ALARM_SNOOZED, alarmId, context.getString(R.string.clock_snooze_paid, a.snoozeMinutes, price))) {
            return false
        }
        if (!clock.snooze(alarmId)) return false
        if (a.type.snoozeBreaksStreak && Streaks.counts(a, now())) miss(a.type)
        return true
    }

    /** True if the hero has the coins for the next snooze of [r]. */
    suspend fun canAffordSnooze(r: Ringing): Boolean = r.snoozeCost <= 0 || game.profile().coins >= r.snoozeCost

    /**
     * The user stopped a ring ("I'm up", "Done", ...). For a tracked type this is a success, unless
     * it was snoozed first and that type doesn't allow snoozing. Returns the reward message, if any.
     */
    suspend fun dismissed(r: Ringing): String? {
        if (r.kind != RingKind.ALARM) return null
        val a = r.alarmId?.let { clock.alarm(it) } ?: return null
        if (!Streaks.counts(a, now())) return null
        if (a.type.snoozeBreaksStreak && a.snoozeCount > 0) return null // already counted as a miss
        return success(a.type, a.id)
    }

    /** Nobody stopped the alarm before it went quiet: a miss for its type. */
    fun ignored(r: Ringing) {
        if (r.kind != RingKind.ALARM) return
        val a = r.alarmId?.let { clock.alarm(it) } ?: return
        if (Streaks.counts(a, now())) miss(a.type)
    }

    /** "I'm heading to bed": counts as going to sleep, from the reminder until an hour after bedtime. */
    suspend fun checkIn(): Boolean {
        val night = clock.checkInNight() ?: return false
        clock.recordCheckIn(night)
        success(AlarmType.SLEEP, null)
        return true
    }

    /**
     * Records a success for [type] today and, the first time today, pays out: the type's XP (more
     * as the streak grows) and coins, plus a bonus at streak milestones.
     */
    suspend fun success(type: AlarmType, refId: String?): String? {
        if (!type.tracked) return null
        val day = Streaks.dayFor(type, now(), zone())
        var isNew = false
        val s = clock.updateStreak(type) { old -> Streaks.success(old, day).also { isNew = it.second }.first }
        if (!isNew) return null
        val xp = Streaks.xpFor(type, s.current)
        val bonus = if (s.current in Streaks.MILESTONES) s.current else 0
        val coins = type.coins + bonus
        val name = context.getString(typeName(type))
        var message = context.getString(R.string.clock_streak_success, name, s.current, xp, coins)
        if (bonus > 0) message += " " + context.getString(R.string.clock_streak_milestone, s.current, bonus)
        game.apply(eventFor(type), refId, xp = xp, coins = coins, message = message)
        return message
    }

    private fun miss(type: AlarmType) {
        if (!type.tracked) return
        val day = Streaks.dayFor(type, now(), zone())
        val before = clock.streak(type).current
        val after = clock.updateStreak(type) { Streaks.miss(it, day) }
        if (before > 0 && after.current == 0) game.notify(context.getString(R.string.clock_streak_broken, context.getString(typeName(type)), before))
    }

    /** A common timer linked to a habit ran out: count it towards that habit for today. */
    suspend fun timerDone(habitId: String, label: String) {
        val h = habits.get(habitId) ?: return
        // Only "build" habits; tapping a "break" habit would log a slip.
        if (h.kind != HabitKind.BUILD || h.archived) return
        habits.tap(habitId)
        game.notify(context.getString(R.string.clock_timer_habit_done, label.ifBlank { h.title }))
    }

    companion object {
        fun eventFor(type: AlarmType) = when (type) {
            AlarmType.WAKE_UP -> EventTypes.WOKE_UP
            AlarmType.SLEEP -> EventTypes.BEDTIME_CHECK_IN
            else -> EventTypes.ALARM_DONE
        }

        fun typeName(type: AlarmType) = when (type) {
            AlarmType.REGULAR -> R.string.clock_type_regular
            AlarmType.WAKE_UP -> R.string.clock_type_wake_up
            AlarmType.SLEEP -> R.string.clock_type_sleep
            AlarmType.WORKOUT -> R.string.clock_type_workout
            AlarmType.MEDICINE -> R.string.clock_type_medicine
        }
    }
}
