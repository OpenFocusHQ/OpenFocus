package com.openfocushq.openfocus.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.openfocushq.openfocus.MainActivity
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.Alarm
import com.openfocushq.openfocus.clock.Bedtime
import com.openfocushq.openfocus.clock.BedtimeSchedule
import com.openfocushq.openfocus.clock.ClockReceiver
import com.openfocushq.openfocus.clock.RingActivity
import com.openfocushq.openfocus.clock.RingKind
import com.openfocushq.openfocus.clock.RingService
import com.openfocushq.openfocus.clock.Ringing
import com.openfocushq.openfocus.clock.StopwatchState
import com.openfocushq.openfocus.clock.TimerState
import com.openfocushq.openfocus.clock.formatDuration
import com.openfocushq.openfocus.data.prefs.ActiveFocus
import android.media.AudioAttributes
import android.media.RingtoneManager

object Notifications {
    const val CH_FOCUS = "focus"
    const val CH_REMINDERS = "reminders"
    const val FOCUS_ONGOING_ID = 1001
    const val FOCUS_DONE_ID = 1002
    const val REMINDER_ID = 1003
    const val CH_CLOCK = "clock"
    const val CH_RING = "clock_ring"
    const val CH_RING_FALLBACK = "clock_ring_sound"
    const val TIMER_ID = 1101
    const val STOPWATCH_ID = 1102
    const val RING_ID = 1103
    const val RING_FALLBACK_ID = 1104
    const val BEDTIME_ID = 1105

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_FOCUS, "Focus sessions", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_REMINDERS, "Habit reminders", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(
            NotificationChannel(CH_CLOCK, context.getString(R.string.clock_channel_running), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) },
        )
        // RingService plays the sound itself, so this channel stays silent to avoid a double alert.
        nm.createNotificationChannel(
            NotificationChannel(CH_RING, context.getString(R.string.clock_channel_ringing), NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null); enableVibration(false) },
        )
        // Only used when the ringing service can't start; then the notification itself makes the noise.
        nm.createNotificationChannel(
            NotificationChannel(CH_RING_FALLBACK, context.getString(R.string.clock_channel_fallback), NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                },
        )
    }

    private fun openApp(context: Context, route: String? = null): PendingIntent =
        PendingIntent.getActivity(
            context, route.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun focusOngoing(context: Context, s: ActiveFocus?): Notification =
        NotificationCompat.Builder(context, CH_FOCUS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(if (s?.label.isNullOrBlank()) "Focusing" else "Focusing: ${s?.label}")
            .setContentText(if (s?.deep == true) "Deep focus — only allowed apps are available" else "Distracting apps are blocked")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(s?.endsAt ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openApp(context, "focus"))
            .build()

    fun focusComplete(context: Context, minutes: Int, xp: Int) = notify(
        context, FOCUS_DONE_ID,
        NotificationCompat.Builder(context, CH_FOCUS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Focus session complete!")
            .setContentText(context.getString(R.string.minutes_done_xp_time_for_a, minutes, xp))
            .setAutoCancel(true)
            .setContentIntent(openApp(context, "focus"))
            .build(),
    )

    fun habitReminder(context: Context, pending: Int, line: String) = notify(
        context, REMINDER_ID,
        NotificationCompat.Builder(context, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("$pending habit${if (pending > 1) "s" else ""} left today")
            .setContentText(line)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, "habits"))
            .build(),
    )

    private fun clockAction(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        context, code, Intent(context, ClockReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ringAction(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getService(
        context, code, RingService.actionIntent(context, action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Ongoing countdown while the timer runs or is paused; removed when it's idle. */
    fun timer(context: Context, t: TimerState, now: Long) {
        if (t.idle) return cancel(context, TIMER_ID)
        val title = t.label.ifBlank { context.getString(R.string.clock_timer) }
        val b = NotificationCompat.Builder(context, CH_CLOCK)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(openApp(context, "timer"))
            .addAction(0, context.getString(R.string.clock_cancel), clockAction(context, ClockReceiver.ACTION_TIMER_CANCEL, 3))
        if (t.running) {
            b.setUsesChronometer(true).setChronometerCountDown(true).setWhen(t.endsAt!!).setShowWhen(true)
                .addAction(0, context.getString(R.string.clock_pause), clockAction(context, ClockReceiver.ACTION_TIMER_PAUSE, 1))
        } else {
            b.setContentText(context.getString(R.string.clock_paused_at, formatDuration(t.remaining(now) + 999))).setShowWhen(false)
                .addAction(0, context.getString(R.string.clock_resume), clockAction(context, ClockReceiver.ACTION_TIMER_RESUME, 2))
        }
        notify(context, TIMER_ID, b.build())
    }

    /** Ongoing stopwatch while it runs or holds a time; removed after a reset. */
    fun stopwatch(context: Context, s: StopwatchState, now: Long) {
        if (s.idle) return cancel(context, STOPWATCH_ID)
        val b = NotificationCompat.Builder(context, CH_CLOCK)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.clock_stopwatch))
            .setOngoing(s.running)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(openApp(context, "stopwatch"))
        if (s.running) {
            b.setUsesChronometer(true).setWhen(now - s.elapsed(now)).setShowWhen(true)
                .addAction(0, context.getString(R.string.clock_pause), clockAction(context, ClockReceiver.ACTION_STOPWATCH_PAUSE, 4))
        } else {
            b.setContentText(context.getString(R.string.clock_paused_at, formatDuration(s.elapsed(now)))).setShowWhen(false)
                .addAction(0, context.getString(R.string.clock_resume), clockAction(context, ClockReceiver.ACTION_STOPWATCH_RESUME, 5))
        }
        notify(context, STOPWATCH_ID, b.build())
    }

    private fun ringBuilder(context: Context, channel: String, r: Ringing, fullScreen: Boolean): NotificationCompat.Builder {
        val timer = r.kind == RingKind.TIMER
        val ringScreen = PendingIntent.getActivity(
            context, 0, Intent(context, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(r.label.ifBlank { context.getString(if (timer) R.string.clock_times_up else R.string.clock_alarm) })
            .setContentText(context.getString(if (timer) R.string.clock_timer_finished else R.string.clock_alarm_ringing))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        // The ring screen needs RingService running, so only the service's notification opens it.
        if (fullScreen) b.setFullScreenIntent(ringScreen, true).setContentIntent(ringScreen)
        return b
    }

    /** Notification for [com.openfocushq.openfocus.clock.RingService] while it rings. */
    fun ringing(context: Context, r: Ringing): Notification {
        val timer = r.kind == RingKind.TIMER
        val b = ringBuilder(context, CH_RING, r, fullScreen = true)
            .setOngoing(true)
            .addAction(
                0, context.getString(if (timer) R.string.clock_stop else com.openfocushq.openfocus.ui.clock.AlarmTypeUi.doneLabel(r.type)),
                ringAction(context, RingService.ACTION_DISMISS, 10),
            )
        if (r.canSnooze) {
            b.addAction(
                0,
                when {
                    timer -> context.getString(R.string.clock_plus_one_minute)
                    r.snoozeCost > 0 -> context.getString(R.string.clock_snooze_n_cost, r.snoozeMinutes, r.snoozeCost)
                    else -> context.getString(R.string.clock_snooze_n, r.snoozeMinutes)
                },
                ringAction(context, if (timer) RingService.ACTION_ADD_MINUTE else RingService.ACTION_SNOOZE, 11),
            )
        }
        return b.build()
    }

    /** Used only if the ringing service couldn't be started: a one-off loud notification. */
    fun ringFallback(context: Context, r: Ringing) = notify(
        context, RING_FALLBACK_ID,
        ringBuilder(context, CH_RING_FALLBACK, r, fullScreen = false)
            .setContentIntent(openApp(context, if (r.kind == RingKind.TIMER) "timer" else "alarms"))
            .setAutoCancel(true)
            .build(),
    )

    private fun upcomingId(alarmId: String) = 0x2000_0000 or (alarmId.hashCode() and 0x0FFF_FFFF)

    /** "Upcoming alarm 07:00" shortly before it rings, with a button to skip this one. */
    fun upcoming(context: Context, alarm: Alarm, at: Long) {
        val skip = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, ClockReceiver::class.java).setAction(ClockReceiver.ACTION_SKIP_NEXT)
                .setData(android.net.Uri.parse("openfocus://alarm/${alarm.id}")).putExtra(ClockReceiver.EXTRA_ID, alarm.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(at))
        notify(
            context, upcomingId(alarm.id),
            NotificationCompat.Builder(context, CH_CLOCK)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(context.getString(R.string.clock_upcoming_alarm))
                .setContentText(listOf(time, alarm.label).filter { it.isNotBlank() }.joinToString(" · "))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setSilent(true)
                .setContentIntent(openApp(context, "alarms"))
                .addAction(0, context.getString(R.string.clock_skip_this_one), skip)
                .setTimeoutAfter((at - System.currentTimeMillis()).coerceAtLeast(1))
                .build(),
        )
    }

    fun cancelUpcoming(context: Context, alarmId: String) = cancel(context, upcomingId(alarmId))

    /** "Bedtime in 30 min", with a button to check in for the bedtime reward. */
    fun bedtimeReminder(context: Context, b: Bedtime, bedAt: Long) {
        val fmt = android.text.format.DateFormat.getTimeFormat(context)
        val minutes = ((bedAt - System.currentTimeMillis() + 59_999) / 60_000).coerceAtLeast(0)
        val sleep = BedtimeSchedule.sleepMinutes(b)
        val wakeAt = BedtimeSchedule.endOf(b, bedAt)
        val checkIn = PendingIntent.getBroadcast(
            context, 0, Intent(context, ClockReceiver::class.java).setAction(ClockReceiver.ACTION_BEDTIME_CHECK_IN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notify(
            context, BEDTIME_ID,
            NotificationCompat.Builder(context, CH_REMINDERS)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(context.getString(R.string.clock_bedtime_in, minutes, fmt.format(java.util.Date(bedAt))))
                .setContentText(context.getString(R.string.clock_bedtime_reminder_text, fmt.format(java.util.Date(wakeAt)), sleep / 60, sleep % 60))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openApp(context, "bedtime"))
                .addAction(0, context.getString(R.string.clock_heading_to_bed_xp, com.openfocushq.openfocus.core.GameRules.BEDTIME_XP), checkIn)
                .setTimeoutAfter((bedAt - System.currentTimeMillis()).coerceAtLeast(0) + 60 * 60_000L)
                .build(),
        )
    }

    fun cancelBedtime(context: Context) = cancel(context, BEDTIME_ID)

    private fun cancel(context: Context, id: Int) {
        NotificationManagerCompat.from(context).cancel(id)
    }

    private fun notify(context: Context, id: Int, n: Notification) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ||
            android.os.Build.VERSION.SDK_INT < 33
        ) {
            runCatching { NotificationManagerCompat.from(context).notify(id, n) }
        }
    }
}
