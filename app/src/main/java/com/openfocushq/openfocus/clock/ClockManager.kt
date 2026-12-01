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

/** Something that is ringing right now. Lives in memory only, owned by [RingService]. */
data class Ringing(val kind: RingKind, val alarmId: String?, val label: String)

/**
 * Owns the stopwatch, the countdown timer and alarms. State is persisted in [ClockStore]; alarms and
 * the timer are handed to AlarmManager so they ring even when the app isn't running, and
 * [rescheduleAll] puts them back after a reboot, update or clock change.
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

    private val alarmManager: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    // ---- Stopwatch ----

    fun stopwatchStart() = updateStopwatch { it.start(now()) }
    fun stopwatchPause() = updateStopwatch { it.pause(now()) }
    fun stopwatchLap() = updateStopwatch { it.lap(now()) }
    fun stopwatchReset() = updateStopwatch { it.reset() }

    private fun updateStopwatch(f: (StopwatchState) -> StopwatchState) {
        val s = store.update { it.copy(stopwatch = f(it.stopwatch)) }.stopwatch
        Notifications.stopwatch(context, s, now())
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
        Notifications.timer(context, value.timer, now())
        ring(Ringing(RingKind.TIMER, null, t.label))
    }

    // ---- Alarms ----

    fun newAlarm(hour: Int, minute: Int) = Alarm(id = newId(), hour = hour, minute = minute)

    fun saveAlarm(alarm: Alarm) {
        store.update { s ->
            val exists = s.alarms.any { it.id == alarm.id }
            s.copy(alarms = (if (exists) s.alarms.map { if (it.id == alarm.id) alarm else it } else s.alarms + alarm).sortedBy { it.minuteOfDay })
        }
        scheduleAlarm(alarm)
    }

    fun setAlarmEnabled(id: String, enabled: Boolean) {
        val a = value.alarms.firstOrNull { it.id == id } ?: return
        // Turning an alarm off also drops any pending snooze.
        saveAlarm(a.copy(enabled = enabled, snoozedUntil = if (enabled) a.snoozedUntil else null))
    }

    fun deleteAlarm(id: String) {
        alarmManager.cancel(alarmIntent(id))
        store.update { s -> s.copy(alarms = s.alarms.filterNot { it.id == id }) }
    }

    /** The soonest alarm that will ring, with its time. */
    fun nextAlarm(state: ClockState = value): Pair<Alarm, Long>? =
        state.alarms.mapNotNull { a -> AlarmSchedule.nextFire(a, now())?.let { a to it } }.minByOrNull { it.second }

    private fun scheduleAlarm(alarm: Alarm) {
        val pi = alarmIntent(alarm.id)
        val at = AlarmSchedule.nextFire(alarm, now())
        if (at != null) setExact(at, pi) else alarmManager.cancel(pi)
    }

    /** Called by [ClockReceiver] when an alarm goes off. */
    fun onAlarmFired(id: String) {
        val a = value.alarms.firstOrNull { it.id == id } ?: return
        val after = AlarmSchedule.afterRing(a)
        store.update { s -> s.copy(alarms = s.alarms.map { if (it.id == id) after else it }) }
        scheduleAlarm(after)
        ring(Ringing(RingKind.ALARM, id, a.label))
    }

    fun snooze(id: String) {
        val a = value.alarms.firstOrNull { it.id == id } ?: return
        saveAlarm(AlarmSchedule.snooze(a, now()))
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

    private fun alarmIntent(id: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ClockReceiver::class.java).setAction(ClockReceiver.ACTION_ALARM)
            .setData(Uri.parse("openfocus://alarm/$id")).putExtra(ClockReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun timerIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ClockReceiver::class.java).setAction(ClockReceiver.ACTION_TIMER),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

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
