package com.openfocushq.openfocus.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.openfocushq.openfocus.OpenFocusApp

/** Not exported: alarm/timer firing plus the buttons on the timer and stopwatch notifications. */
class ClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val clock = (context.applicationContext as OpenFocusApp).container.clock
        when (intent.action) {
            ACTION_ALARM -> intent.getStringExtra(EXTRA_ID)?.let { clock.onAlarmFired(it) }
            ACTION_TIMER -> clock.onTimerFired()
            ACTION_TIMER_PAUSE -> clock.timerPause()
            ACTION_TIMER_RESUME -> clock.timerResume()
            ACTION_TIMER_CANCEL -> clock.timerCancel()
            ACTION_STOPWATCH_PAUSE -> clock.stopwatchPause()
            ACTION_STOPWATCH_RESUME -> clock.stopwatchStart()
        }
    }

    companion object {
        const val ACTION_ALARM = "com.openfocushq.openfocus.clock.ALARM"
        const val ACTION_TIMER = "com.openfocushq.openfocus.clock.TIMER"
        const val ACTION_TIMER_PAUSE = "com.openfocushq.openfocus.clock.TIMER_PAUSE"
        const val ACTION_TIMER_RESUME = "com.openfocushq.openfocus.clock.TIMER_RESUME"
        const val ACTION_TIMER_CANCEL = "com.openfocushq.openfocus.clock.TIMER_CANCEL"
        const val ACTION_STOPWATCH_PAUSE = "com.openfocushq.openfocus.clock.STOPWATCH_PAUSE"
        const val ACTION_STOPWATCH_RESUME = "com.openfocushq.openfocus.clock.STOPWATCH_RESUME"
        const val EXTRA_ID = "id"
    }
}

/**
 * Exported for system broadcasts only. AlarmManager forgets everything on reboot, and clock or time
 * zone changes move "07:00", so all it does is re-register alarms and the timer.
 */
class ClockRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        (context.applicationContext as OpenFocusApp).container.clock.rescheduleAll()
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
