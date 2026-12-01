package com.openfocushq.openfocus.ui.clock

import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.Alarm
import com.openfocushq.openfocus.clock.AlarmType
import com.openfocushq.openfocus.clock.Bedtime
import com.openfocushq.openfocus.clock.BedtimeSchedule
import com.openfocushq.openfocus.clock.ClockState
import com.openfocushq.openfocus.clock.ClockTool
import com.openfocushq.openfocus.core.GameRules
import com.openfocushq.openfocus.ui.components.SectionHeader
import com.openfocushq.openfocus.ui.components.appContainer
import kotlin.math.cos
import kotlin.math.sin

/**
 * The bedtime schedule: when to go to bed and get up, on which nights, a reminder, the wake-up
 * alarm, and optional Do Not Disturb and app blocking overnight.
 */
@Composable
fun BedtimePanel() {
    val c = appContainer()
    val context = LocalContext.current
    val state by c.clock.state.collectAsState()
    val b = state.bedtime
    val now = rememberNow(true, 30_000)
    val askNotifications = rememberNotificationAsk()
    var editing by remember { mutableStateOf<String?>(null) } // "bed" or "wake"
    var dndAccess by remember { mutableStateOf(c.clock.canUseDnd()) }
    var askDnd by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        dndAccess = c.clock.canUseDnd()
        onPauseOrDispose { }
    }
    fun set(f: (Bedtime) -> Bedtime) = c.clock.updateBedtime(f)

    Card(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            SwitchRow(stringResource(R.string.clock_bedtime_schedule), b.enabled, stringResource(R.string.clock_bedtime_schedule_hint)) { on ->
                if (on) askNotifications()
                set { it.copy(enabled = on) }
            }
        }
    }
    if (b.enabled && b.wakeAlarm) PermissionHints(fullScreen = true)

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BedtimeDial(b)
        BedtimeStatus(state, now)
        // Bedtime feeds two streaks: getting up with the wake-up alarm, and checking in at bedtime.
        StreakRow(
            state, emptyList(),
            listOf(AlarmType.SLEEP, AlarmType.WAKE_UP).filter { b.enabled || c.clock.streak(it, state).best > 0 }, showAll = true,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeTile(Icons.Filled.Bedtime, stringResource(R.string.clock_bedtime), formatAlarmTime(b.bedHour, b.bedMinute), Modifier.weight(1f)) { editing = "bed" }
            TimeTile(Icons.Filled.WbSunny, stringResource(R.string.clock_wake_up), formatAlarmTime(b.wakeHour, b.wakeMinute), Modifier.weight(1f)) { editing = "wake" }
        }
    }

    CheckInCard(state)

    SectionHeader(stringResource(R.string.clock_schedule))
    Card(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.clock_bedtime_nights), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 8.dp))
            DayPicker(b.days) { d -> set { it.copy(days = d) } }
            Text(stringResource(R.string.clock_bedtime_nights_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            HorizontalDivider()
            ChoiceRow(
                stringResource(R.string.clock_bedtime_reminder), b.reminderMinutes, Bedtime.REMINDER_CHOICES,
                label = { if (it == 0) stringResource(R.string.clock_off) else stringResource(R.string.clock_n_min_before, it) },
            ) { v -> set { it.copy(reminderMinutes = v) } }
        }
    }

    SectionHeader(stringResource(R.string.clock_wake_up_alarm))
    val wake = state.alarms.firstOrNull { it.id == Bedtime.ALARM_ID }
    Card(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            SwitchRow(stringResource(R.string.clock_wake_up_alarm), b.wakeAlarm,
                stringResource(R.string.clock_wake_reward_hint, GameRules.WAKE_XP, GameRules.WAKE_COINS)) { v -> set { it.copy(wakeAlarm = v) } }
            if (b.wakeAlarm) {
                val a = wake ?: Alarm(Bedtime.ALARM_ID, b.wakeHour, b.wakeMinute)
                HorizontalDivider()
                SoundRow(stringResource(R.string.clock_ringtone), Sound(a.ringtone, a.ringtoneName)) { snd ->
                    c.clock.updateWakeAlarm { it.copy(ringtone = snd.uri, ringtoneName = snd.name) }
                }
                HorizontalDivider()
                SwitchRow(stringResource(R.string.clock_vibrate), a.vibrate) { v -> c.clock.updateWakeAlarm { it.copy(vibrate = v) } }
                HorizontalDivider()
                ChoiceRow(
                    stringResource(R.string.clock_snooze_interval), a.snoozeMinutes, Alarm.SNOOZE_MINUTE_CHOICES,
                    label = { if (it == 0) stringResource(R.string.clock_off) else stringResource(R.string.clock_min, it) },
                ) { v -> c.clock.updateWakeAlarm { it.copy(snoozeMinutes = v) } }
            }
        }
    }

    SectionHeader(stringResource(R.string.clock_bedtime_mode))
    Card(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            SwitchRow(
                stringResource(R.string.clock_bedtime_dnd), b.dnd && dndAccess,
                stringResource(if (dndAccess) R.string.clock_bedtime_dnd_hint else R.string.clock_bedtime_dnd_needs_access),
            ) { v -> if (v && !dndAccess) askDnd = true else set { it.copy(dnd = v) } }
            HorizontalDivider()
            SwitchRow(stringResource(R.string.clock_bedtime_block), b.blockApps, stringResource(R.string.clock_bedtime_block_hint)) { v ->
                set { it.copy(blockApps = v) }
            }
        }
    }

    editing?.let { which ->
        val bed = which == "bed"
        TimeDialog(
            title = stringResource(if (bed) R.string.clock_bedtime else R.string.clock_wake_up),
            hour = if (bed) b.bedHour else b.wakeHour, minute = if (bed) b.bedMinute else b.wakeMinute,
            onDone = { h, m ->
                set { if (bed) it.copy(bedHour = h, bedMinute = m) else it.copy(wakeHour = h, wakeMinute = m) }
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
    if (askDnd) {
        AlertDialog(
            onDismissRequest = { askDnd = false },
            title = { Text(stringResource(R.string.clock_bedtime_dnd)) },
            text = { Text(stringResource(R.string.clock_bedtime_dnd_explain)) },
            confirmButton = {
                TextButton(onClick = {
                    askDnd = false
                    set { it.copy(dnd = true) } // takes effect once access is granted
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                }) { Text(stringResource(R.string.clock_allow)) }
            },
            dismissButton = { TextButton(onClick = { askDnd = false }) { Text(stringResource(R.string.clock_cancel)) } },
        )
    }
}

@Composable
private fun BedtimeStatus(state: ClockState, now: Long) {
    val b = state.bedtime
    val night = BedtimeSchedule.currentNight(b, now)
    val next = BedtimeSchedule.nextBedtime(b, now)
    val text = when {
        !b.enabled -> stringResource(R.string.clock_bedtime_off)
        b.days.isEmpty() -> stringResource(R.string.clock_bedtime_no_nights)
        night != null -> stringResource(R.string.clock_bedtime_now, untilText(night.second - now))
        next != null -> stringResource(R.string.clock_bedtime_starts_in, untilText(next - now))
        else -> ""
    }
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
}

/** "Heading to bed?" with the check-in reward, shown from the reminder until an hour after bedtime. */
@Composable
internal fun CheckInCard(state: ClockState) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    rememberNow(true, 30_000) // re-evaluate the window as time passes
    if (c.clock.checkInNight(state) == null) return
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bedtime, null, Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.clock_heading_to_bed_q), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.clock_check_in_reward, GameRules.BEDTIME_XP, GameRules.BEDTIME_COINS),
                    style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { scope.launch { c.clockRewards.checkIn() } }) { Text(stringResource(R.string.clock_check_in)) }
        }
    }
}

@Composable
private fun TimeTile(icon: ImageVector, title: String, time: String, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(time, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

/** A 24-hour ring with the night drawn as an arc, midnight at the top; sleep length in the middle. */
@Composable
private fun BedtimeDial(b: Bedtime) {
    val primary = if (b.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val track = MaterialTheme.colorScheme.surfaceVariant
    val tick = MaterialTheme.colorScheme.outline
    val sleep = BedtimeSchedule.sleepMinutes(b)
    val summary = stringResource(R.string.clock_h_min, sleep / 60, sleep % 60)
    Box(
        Modifier.size(220.dp).semantics { contentDescription = summary },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 26.dp.toPx()
            val inset = stroke / 2
            val s = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, topLeft = Offset(inset, inset), size = s, style = Stroke(stroke))
            val start = b.bedMinuteOfDay / 1440f * 360f - 90f
            drawArc(primary, start, sleep / 1440f * 360f, false, topLeft = Offset(inset, inset), size = s,
                style = Stroke(stroke, cap = StrokeCap.Round))
            // Hour ticks inside the ring.
            val r = size.minDimension / 2 - stroke - 8.dp.toPx()
            for (h in 0 until 24) {
                val a = Math.toRadians(h * 15.0 - 90)
                val len = if (h % 6 == 0) 10.dp.toPx() else 4.dp.toPx()
                val cx = size.width / 2; val cy = size.height / 2
                drawLine(
                    tick, Offset(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat()),
                    Offset(cx + ((r - len) * cos(a)).toFloat(), cy + ((r - len) * sin(a)).toFloat()),
                    strokeWidth = 2.dp.toPx(),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(summary, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.clock_of_sleep), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TimeDialog(title: String, hour: Int, minute: Int, onDone: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var h by remember { mutableIntStateOf(hour) }
    var m by remember { mutableIntStateOf(minute) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimeWheels(hour, minute, DateFormat.is24HourFormat(context)) { nh, nm -> h = nh; m = nm } },
        confirmButton = { TextButton(onClick = { onDone(h, m) }) { Text(stringResource(R.string.clock_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.clock_cancel)) } },
    )
}

/** One line on the Alarms tab: tonight's bedtime and wake-up, tapping through to the Bedtime tab. */
@Composable
internal fun BedtimeSummary(state: ClockState, now: Long, onOpen: () -> Unit) {
    val b = state.bedtime
    if (!b.enabled || b.days.isEmpty()) return
    Card(onClick = onOpen, shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bedtime, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.clock_bedtime), style = MaterialTheme.typography.titleSmall)
                Text(
                    "${formatAlarmTime(b.bedHour, b.bedMinute)} – ${formatAlarmTime(b.wakeHour, b.wakeMinute)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            BedtimeSchedule.nextBedtime(b, now)?.let {
                if (BedtimeSchedule.currentNight(b, now) == null) {
                    Text(stringResource(R.string.clock_in_x, untilText(it - now)), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** On the Today screen: the next alarm, tonight's bedtime and the bedtime check-in. */
@Composable
fun TodayClockCard(nav: NavController) {
    val c = appContainer()
    val state by c.clock.state.collectAsState()
    val now = rememberNow(true, 30_000)
    val next = remember(state, now) { c.clock.nextAlarm(state) }
    val b = state.bedtime
    val bedtimeOn = b.enabled && b.days.isNotEmpty()
    val hasStreaks = AlarmType.TRACKED.any { c.clock.streak(it, state).best > 0 }
    if (next == null && !bedtimeOn && !hasStreaks) return
    CheckInCard(state)
    StreakRow(state, c.clock.userAlarms(state) + listOfNotNull(state.alarms.firstOrNull { it.id == Bedtime.ALARM_ID && it.enabled }))
    if (next == null && !bedtimeOn) return
    Card(
        onClick = {
            c.clock.tool.value = if (bedtimeOn) ClockTool.BEDTIME else ClockTool.ALARMS
            nav.navigate("clock")
        },
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            next?.let { (a, at) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Alarm, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.clock_today_next_alarm, formatDayTime(at), untilText(at - now)) +
                            a.label.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (bedtimeOn) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Bedtime, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.clock_today_bedtime, formatAlarmTime(b.bedHour, b.bedMinute), formatAlarmTime(b.wakeHour, b.wakeMinute)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
