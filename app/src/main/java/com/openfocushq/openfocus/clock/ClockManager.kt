package com.openfocushq.openfocus.clock

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.openfocushq.openfocus.MainActivity
import com.openfocushq.openfocus.data.db.newId
import com.openfocushq.openfocus.notifications.Notifications

/** Which panel the Focus tab shows. */
enum class ClockTool(val route: String) {
    FOCUS("focus"), TIMER("timer"), STOPWATCH("stopwatch"), ALARMS("alarms");

    companion object {
        fun fromRoute(route: String?): ClockTool? = entries.firstOrNull { it.route == route }
    }
}

enum class RingKind { ALARM, TIMER }

/**
 * Something that is ringing right now. Lives in memory only, owned by [RingService].
 * [ringtone] follows [Alarm.ringtone]: null = default alarm sound, [Alarm.SILENT] = none.
 * For a timer, [canSnooze] means "+1 min" is offered.
 */
data class Ringing(
    val kind: RingKind,
    val alarmId: String?,
    val label: String,
    val ringtone: String? = null,
    val vibrate: Boolean = true,
    val canSnooze: Boolean = true,
    val snoozeMinutes: Int = Alarm.DEFAULT_SNOOZE_MINUTES,
)

/**
 * Owns the stopwatch, the countdown timer, timer presets and alarms. State is persisted in
 * [ClockStore]; alarms and the timer are handed to AlarmManager so they ring even when the app
 * isn't running, and [rescheduleAll] puts them back after a reboot, update or clock change.
 */
class ClockManager(
    private val context: Context,
    internal val store: ClockStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val state: StateFlow<ClockState> = store.state
    val value: ClockState get() = store.value

    private val _ringing = MutableStateFlow<Ringing?>(null)
    val ringing: StateFlow<Ringing?> = _ringing.asStateFlow()

    /** The panel the Focus tab should show; notifications and deep links set it. */
    val tool = MutableStateFlow(ClockTool.FOCUS)

    /** Floating timer / stopwatch window shown over other apps. */
    val floating = FloatingClock(context, this)

    private val alarmManager: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    // ---- Stopwatch ----

    fun stopwatchStart() = updateStopwatch { it.start(now()) }
    fun stopwatchPause() = updateStopwatch { it.pause(now()) }
    fun stopwatchLap() = updateStopwatch { it.lap(now()) }
    fun stopwatchReset() = updateStopwatch { it.reset() }

    private fun updateStopwatch(f: (StopwatchState) -> StopwatchState) {
        val s = store.update { it.copy(stopwatch = f(it.stopwatch)) }.stopwatch
        Notifications.stopwatch(context, s, now())
        if (s.idle) floating.hideIf(ClockTool.STOPWATCH)
    }

    // ---- Timer ----

    fun timerStart(durationMs: Long, label: String = value.timer.label) =
        updateTimer { it.start(now(), durationMs, label.trim()) }

    fun timerPause() = updateTimer { it.pause(now()) }
    fun timerResume() = updateTimer { it.resume(now()) }
    fun timerAddMinute() = updateTimer { it.addMinute() }
    fun timerCancel() = updateTimer { it.cancel() }

    private fun updateTimer(f: (TimerState) -> TimerState) {
        store.update { it.copy(timer = f(it.timer)) }
        scheduleTimer()
    }

    private fun scheduleTimer() {
        val t = value.timer
        val pi = timerIntent()
        val endsAt = t.endsAt
        if (endsAt != null) setExact(endsAt, pi) else alarmManager.cancel(pi)
        Notifications.timer(context, t, now())
        if (t.idle) floating.hideIf(ClockTool.TIMER)
    }

    /** Called by [ClockReceiver] when the timer's alarm goes off. */
    fun onTimerFired() {
        val t = value.timer
        val endsAt = t.endsAt ?: return // cancelled, or already rung
        // Woken early (e.g. the clock was changed): wait for the real end instead.
        if (endsAt > now() + EARLY_FIRE_SLACK_MS) {
            scheduleTimer()
            return
        }
        store.update { it.copy(timer = t.cancel()) }
        scheduleTimer()
        val s = value.settings
        ring(Ringing(RingKind.TIMER, null, t.label, s.timerRingtone, s.timerVibrate, canSnooze = true))
    }

    // ---- Timer presets ----

    fun savePreset(preset: TimerPreset) = store.update { s ->
        val exists = s.presets.any { it.id == preset.id }
        s.copy(presets = if (exists) s.presets.map { if (it.id == preset.id) preset else it } else s.presets + preset)
    }

    fun newPreset(name: String, durationMs: Long) = TimerPreset(newId(), name.trim(), durationMs)

    fun deletePreset(id: String) = store.update { s -> s.copy(presets = s.presets.filterNot { it.id == id }) }

    fun startPreset(p: TimerPreset) = timerStart(p.durationMs, p.name)

    // ---- Settings ----

    fun updateSettings(f: (ClockSettings) -> ClockSettings) {
        store.update { it.copy(settings = f(it.settings)) }
        value.alarms.forEach { scheduleUpcoming(it) }
    }

    // ---- Alarms ----

    /** A new alarm with the user's default sound. */
    fun newAlarm(hour: Int, minute: Int) = value.settings.let {
        Alarm(id = newId(), hour = hour, minute = minute, ringtone = it.defaultRingtone, ringtoneName = it.defaultRingtoneName)
    }

    fun saveAlarm(alarm: Alarm) {
        store.update { s ->
            val exists = s.alarms.any { it.id == alarm.id }
            s.copy(alarms = (if (exists) s.alarms.map { if (it.id == alarm.id) alarm else it } else s.alarms + alarm).sortedBy { it.minuteOfDay })
        }
        scheduleAlarm(alarm)
    }

    fun setAlarmEnabled(id: String, enabled: Boolean) {
        val a = alarm(id) ?: return
        // Turning an alarm off also drops any pending snooze and skip.
        saveAlarm(
            if (enabled) a.copy(enabled = true)
            else a.copy(enabled = false, snoozedUntil = null, snoozeCount = 0, skipAt = null),
        )
    }

    fun deleteAlarm(id: String) = deleteAlarms(setOf(id))

    /** Deletes several alarms at once (multi-select). */
    fun deleteAlarms(ids: Set<String>) {
        ids.forEach { id ->
            alarmManager.cancel(alarmIntent(id))
            alarmManager.cancel(upcomingIntent(id))
            Notifications.cancelUpcoming(context, id)
        }
        store.update { s -> s.copy(alarms = s.alarms.filterNot { it.id in ids }) }
    }

    /** Skips the next ring of a repeating alarm (switches a one-off alarm off). */
    fun skipNext(id: String) {
        val a = alarm(id) ?: return
        saveAlarm(AlarmSchedule.skipNext(a, now()).copy(snoozeCount = 0))
    }

    fun unskip(id: String) {
        val a = alarm(id) ?: return
        saveAlarm(a.copy(skipAt = null))
    }

    fun alarm(id: String): Alarm? = value.alarms.firstOrNull { it.id == id }

    /** The soonest alarm that will ring, with its time. */
    fun nextAlarm(state: ClockState = value): Pair<Alarm, Long>? =
        state.alarms.mapNotNull { a -> AlarmSchedule.nextFire(a, now())?.let { a to it } }.minByOrNull { it.second }

    private fun scheduleAlarm(alarm: Alarm) {
        val pi = alarmIntent(alarm.id)
        val at = AlarmSchedule.nextFire(alarm, now())
        if (at != null) setExact(at, pi) else alarmManager.cancel(pi)
        scheduleUpcoming(alarm)
    }

    /** Posts (or schedules) the "upcoming alarm" notice [ClockSettings.UPCOMING_MS] before a scheduled ring. */
    private fun scheduleUpcoming(alarm: Alarm) {
        val pi = upcomingIntent(alarm.id)
        alarmManager.cancel(pi)
        Notifications.cancelUpcoming(context, alarm.id)
        if (!value.settings.upcomingNotice) return
        val at = AlarmSchedule.nextTrigger(alarm, now()) ?: return
        val noticeAt = at - ClockSettings.UPCOMING_MS
        // Not exact: a few minutes either way doesn't matter for a heads-up.
        if (noticeAt <= now()) Notifications.upcoming(context, alarm, at)
        else alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, noticeAt, pi)
    }

    /** Called by [ClockReceiver] when it's time to show the upcoming-alarm notice. */
    fun onUpcoming(id: String) {
        val a = alarm(id) ?: return
        val at = AlarmSchedule.nextTrigger(a, now()) ?: return
        if (value.settings.upcomingNotice && at - now() <= ClockSettings.UPCOMING_MS + EARLY_FIRE_SLACK_MS) {
            Notifications.upcoming(context, a, at)
        } else {
            scheduleUpcoming(a)
        }
    }

    /** Called by [ClockReceiver] when an alarm goes off. */
    fun onAlarmFired(id: String) {
        val a = alarm(id) ?: return
        val t = now()
        val fromSnooze = a.snoozedUntil != null && a.snoozedUntil <= t + EARLY_FIRE_SLACK_MS
        val after = AlarmSchedule.afterRing(a, t, fromSnooze)
        store.update { s -> s.copy(alarms = s.alarms.map { if (it.id == id) after else it }) }
        scheduleAlarm(after)
        Notifications.cancelUpcoming(context, id)
        ring(Ringing(RingKind.ALARM, id, a.label, a.ringtone, a.vibrate, after.canSnooze, a.snoozeMinutes))
    }

    /** Snoozes a ringing alarm; returns false if it has no snoozes left. */
    fun snooze(id: String): Boolean {
        val a = alarm(id) ?: return false
        if (!a.canSnooze) return false
        saveAlarm(AlarmSchedule.snooze(a, now()))
        return true
    }

    /** Called by [RingService] when a ring ends without a snooze. */
    fun onRingDismissed(r: Ringing) {
        val id = r.alarmId ?: return
        val a = alarm(id) ?: return
        if (a.deleteAfterRing && !a.repeats) deleteAlarm(id)
        else saveAlarm(a.copy(snoozeCount = 0, snoozedUntil = null))
    }

    // ---- Ringing ----

    private fun ring(r: Ringing) {
        val intent = RingService.ringIntent(context, r)
        // Exact alarms may start a foreground service from the background; inexact ones may not,
        // so fall back to a plain (loud) notification.
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { Notifications.ringFallback(context, r) }
    }

    internal fun setRinging(r: Ringing?) {
        _ringing.value = r
    }

    // ---- Scheduling ----

    /** Re-registers every alarm and the timer. Safe to call any time; used at startup and after reboots. */
    fun rescheduleAll() {
        value.alarms.forEach { scheduleAlarm(it) }
        scheduleTimer()
        Notifications.stopwatch(context, value.stopwatch, now())
    }

    /** False when Android 12+ hasn't granted exact alarms, so alarms may ring a few minutes late. */
    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()

    /** False when Android 14+ won't show the full-screen ringing screen (a heads-up banner shows instead). */
    fun canUseFullScreen(): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun setExact(at: Long, pi: PendingIntent) {
        val exact = canScheduleExact() && runCatching {
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at, showIntent()), pi)
        }.isSuccess
        if (!exact) alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun broadcast(action: String, id: String?): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ClockReceiver::class.java).setAction(action).apply {
            if (id != null) setData(Uri.parse("openfocus://alarm/$id")).putExtra(ClockReceiver.EXTRA_ID, id)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun alarmIntent(id: String) = broadcast(ClockReceiver.ACTION_ALARM, id)
    private fun upcomingIntent(id: String) = broadcast(ClockReceiver.ACTION_UPCOMING, id)
    private fun timerIntent() = broadcast(ClockReceiver.ACTION_TIMER, null)

    /** What tapping the alarm icon in the status bar / lock screen opens. */
    private fun showIntent(): PendingIntent = PendingIntent.getActivity(
        context, 0x0A1A,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, ClockTool.ALARMS.route)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val EARLY_FIRE_SLACK_MS = 5_000L
    }
}
