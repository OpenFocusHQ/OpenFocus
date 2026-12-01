package com.openfocushq.openfocus.ui.focus

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.Alarm
import com.openfocushq.openfocus.clock.AlarmSchedule
import com.openfocushq.openfocus.clock.ClockTool
import com.openfocushq.openfocus.clock.StopwatchState
import com.openfocushq.openfocus.clock.TimerState
import com.openfocushq.openfocus.clock.formatDuration
import com.openfocushq.openfocus.ui.components.SectionHeader
import com.openfocushq.openfocus.ui.components.appContainer
import com.openfocushq.openfocus.ui.theme.NumberStyle
import com.openfocushq.openfocus.ui.theme.Success
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

@Composable
fun ClockTabs(selected: ClockTool, onSelect: (ClockTool) -> Unit) {
    val labels = mapOf(
        ClockTool.FOCUS to R.string.focus,
        ClockTool.TIMER to R.string.clock_timer,
        ClockTool.STOPWATCH to R.string.clock_stopwatch,
        ClockTool.ALARMS to R.string.clock_alarms,
    )
    TabRow(selectedTabIndex = selected.ordinal) {
        ClockTool.entries.forEach { t ->
            // The content overload skips Tab's wide side padding, so "Stopwatch" fits on phones.
            Tab(
                selected = t == selected, onClick = { onSelect(t) }, modifier = Modifier.height(48.dp),
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    stringResource(labels.getValue(t)), Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Ticks [now] while [active], [periodMs] apart. */
@Composable
private fun rememberNow(active: Boolean, periodMs: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        now = System.currentTimeMillis()
        while (active) { delay(periodMs); now = System.currentTimeMillis() }
    }
    return now
}

/** Asks for the notification permission (Android 13+) the first time a clock tool is started. */
@Composable
private fun rememberNotificationAsk(): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return { if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
private fun ProgressRing(fraction: Float, content: @Composable () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.primaryContainer
    Box(Modifier.size(260.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2
            val s = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, topLeft = Offset(inset, inset), size = s, style = Stroke(stroke))
            drawArc(primary, -90f, 360f * fraction.coerceIn(0f, 1f), false, topLeft = Offset(inset, inset), size = s,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
        content()
    }
}

/** Warns when alarms can't ring exactly / full screen, with a button to the right system page. */
@Composable
private fun PermissionHints(fullScreen: Boolean) {
    val c = appContainer()
    val context = LocalContext.current
    var exact by remember { mutableStateOf(c.clock.canScheduleExact()) }
    var full by remember { mutableStateOf(c.clock.canUseFullScreen()) }
    // Re-check when coming back from the settings page.
    LifecycleResumeEffect(Unit) {
        exact = c.clock.canScheduleExact()
        full = c.clock.canUseFullScreen()
        if (exact) c.clock.rescheduleAll()
        onPauseOrDispose { }
    }
    val pkg = Uri.parse("package:${context.packageName}")
    if (!exact && Build.VERSION.SDK_INT >= 31) {
        Hint(stringResource(R.string.clock_exact_hint), stringResource(R.string.clock_allow)) {
            runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)) }
        }
    }
    if (fullScreen && !full && Build.VERSION.SDK_INT >= 34) {
        Hint(stringResource(R.string.clock_full_screen_hint), stringResource(R.string.clock_allow)) {
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)) }
        }
    }
}

@Composable
private fun Hint(text: String, action: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onClick) { Text(action) }
        }
    }
}

// ---------------------------------------------------------------- Timer

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimerPanel() {
    val c = appContainer()
    val state by c.clock.state.collectAsState()
    val t = state.timer
    val askNotifications = rememberNotificationAsk()
    PermissionHints(fullScreen = true)
    if (t.idle) {
        TimerSetup(t) { duration, label ->
            askNotifications()
            c.clock.timerStart(duration, label)
        }
    } else {
        RunningTimer(t)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerSetup(t: TimerState, onStart: (Long, String) -> Unit) {
    val total = t.durationMs / 1000
    var h by remember { mutableIntStateOf((total / 3600).toInt()) }
    var m by remember { mutableIntStateOf((total / 60 % 60).toInt()) }
    var s by remember { mutableIntStateOf((total % 60).toInt()) }
    var label by remember { mutableStateOf(t.label) }
    val ms = (h * 3600L + m * 60L + s) * 1000L
    Card(shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Stepper(h, 23, stringResource(R.string.clock_hours)) { h = it }
                Text(":", style = NumberStyle)
                Stepper(m, 59, stringResource(R.string.clock_minutes)) { m = it }
                Text(":", style = NumberStyle)
                Stepper(s, 59, stringResource(R.string.clock_seconds)) { s = it }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 10, 15, 30, 60).forEach { min ->
                    FilterChip(
                        selected = ms == min * 60_000L,
                        onClick = { h = min / 60; m = min % 60; s = 0 },
                        label = { Text(stringResource(R.string.clock_n_min, min)) },
                    )
                }
            }
            OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.clock_label_optional)) })
            Button(onClick = { onStart(ms, label) }, enabled = ms > 0, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.clock_start))
            }
        }
    }
}

/** A two-digit number with up/down arrows that wrap around. */
@Composable
private fun Stepper(value: Int, max: Int, description: String, onChange: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = { onChange(if (value >= max) 0 else value + 1) }) {
            Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.clock_more, description))
        }
        Text("%02d".format(value), style = NumberStyle)
        IconButton(onClick = { onChange(if (value <= 0) max else value - 1) }) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.clock_less, description))
        }
        Text(description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RunningTimer(t: TimerState) {
    val c = appContainer()
    val now = rememberNow(t.running, 200)
    val left = t.remaining(now)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (t.label.isNotBlank()) Text(t.label, style = MaterialTheme.typography.titleLarge)
        ProgressRing(1f - left.toFloat() / t.durationMs.coerceAtLeast(1)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Round up, so a fresh 5-minute timer reads 5:00 and it hits 0:00 as it rings.
                Text(formatDuration(left + 999), style = NumberStyle)
                Text(
                    stringResource(if (t.paused) R.string.clock_paused else R.string.clock_timer),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { c.clock.timerCancel() }) { Text(stringResource(R.string.clock_cancel)) }
            FilledTonalButton(onClick = { c.clock.timerAddMinute() }) { Text(stringResource(R.string.clock_plus_one_minute)) }
            Button(onClick = { if (t.running) c.clock.timerPause() else c.clock.timerResume() }) {
                Text(stringResource(if (t.running) R.string.clock_pause else R.string.clock_resume))
            }
        }
    }
}

// ---------------------------------------------------------------- Stopwatch

@Composable
fun StopwatchPanel() {
    val c = appContainer()
    val state by c.clock.state.collectAsState()
    val sw = state.stopwatch
    val now = rememberNow(sw.running, 33)
    val askNotifications = rememberNotificationAsk()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val elapsed = sw.elapsed(now)
        // Sweeps once a minute, like a watch's second hand.
        ProgressRing((elapsed % 60_000) / 60_000f) {
            Text(formatDuration(elapsed, hundredths = true), style = NumberStyle.copy(fontSize = 44.sp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                sw.running -> OutlinedButton(onClick = { c.clock.stopwatchLap() }) { Text(stringResource(R.string.clock_lap)) }
                !sw.idle -> OutlinedButton(onClick = { c.clock.stopwatchReset() }) { Text(stringResource(R.string.clock_reset)) }
            }
            Button(onClick = {
                if (sw.running) c.clock.stopwatchPause() else { if (sw.idle) askNotifications(); c.clock.stopwatchStart() }
            }) {
                Text(stringResource(when { sw.running -> R.string.clock_pause; sw.idle -> R.string.clock_start; else -> R.string.clock_resume }))
            }
        }
        if (sw.laps.isNotEmpty()) Laps(sw, now)
    }
}

@Composable
private fun Laps(sw: StopwatchState, now: Long) {
    val splits = sw.lapSplits()
    // Highlight the fastest and slowest laps once there's something to compare.
    val best = if (splits.size >= 2) splits.min() else null
    val worst = if (splits.size >= 2) splits.max() else null
    Column(Modifier.fillMaxWidth()) {
        // The lap in progress first, then finished laps, newest at the top.
        LapRow(splits.size + 1, sw.elapsed(now) - (sw.laps.lastOrNull() ?: 0), sw.elapsed(now), null)
        splits.indices.reversed().forEach { i ->
            HorizontalDivider()
            val color = when (splits[i]) {
                best -> Success
                worst -> MaterialTheme.colorScheme.error
                else -> null
            }
            LapRow(i + 1, splits[i], sw.laps[i], color)
        }
    }
}

@Composable
private fun LapRow(n: Int, split: Long, total: Long, color: androidx.compose.ui.graphics.Color?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp)) {
        val c = color ?: MaterialTheme.colorScheme.onSurface
        Text(stringResource(R.string.clock_lap_n, n), Modifier.weight(1f), color = c)
        Text(formatDuration(split, hundredths = true), Modifier.weight(1f), textAlign = TextAlign.End, color = c)
        Text(formatDuration(total, hundredths = true), Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- Alarms

@Composable
fun AlarmsPanel() {
    val c = appContainer()
    val state by c.clock.state.collectAsState()
    val now = rememberNow(true, 30_000)
    var editing by remember { mutableStateOf<Alarm?>(null) }
    val askNotifications = rememberNotificationAsk()

    PermissionHints(fullScreen = state.alarms.any { it.enabled })
    val next = remember(state, now) { c.clock.nextAlarm(state) }
    Text(
        if (next == null) stringResource(R.string.clock_no_alarms_on)
        else stringResource(R.string.clock_next_alarm_in, untilText(next.second - now)),
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SectionHeader(stringResource(R.string.clock_alarms)) {
        TextButton(onClick = {
            val t = java.time.LocalTime.now().plusHours(1)
            editing = c.clock.newAlarm(t.hour, 0)
        }) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.clock_add_alarm))
        }
    }
    if (state.alarms.isEmpty()) {
        Text(stringResource(R.string.clock_alarms_empty), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    state.alarms.forEach { a ->
        AlarmCard(a, now, onClick = { editing = a }, onToggle = { on ->
            if (on) askNotifications()
            c.clock.setAlarmEnabled(a.id, on)
        })
    }
    editing?.let { a ->
        val isNew = state.alarms.none { it.id == a.id }
        AlarmEditor(
            a, isNew,
            onSave = { askNotifications(); c.clock.saveAlarm(it.copy(enabled = true, snoozedUntil = null)); editing = null },
            onDelete = { c.clock.deleteAlarm(a.id); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun AlarmCard(a: Alarm, now: Long, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val snoozed = a.snoozedUntil?.takeIf { it > now }
    val on = a.enabled || snoozed != null
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    formatAlarmTime(a.hour, a.minute), style = NumberStyle.copy(fontSize = 40.sp),
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                )
                val parts = listOfNotNull(a.label.takeIf { it.isNotBlank() }, daysText(a.days))
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (snoozed != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Snooze, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.clock_snoozed_until, formatTime(snoozed)), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                } else if (a.enabled) {
                    AlarmSchedule.nextTrigger(a, now)?.let {
                        Text(stringResource(R.string.clock_rings_in, untilText(it - now)), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Switch(on, onToggle)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmEditor(a: Alarm, isNew: Boolean, onSave: (Alarm) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val picker = rememberTimePickerState(a.hour, a.minute, DateFormat.is24HourFormat(context))
    var days by remember { mutableStateOf(a.days) }
    var label by remember { mutableStateOf(a.label) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.clock_new_alarm else R.string.clock_edit_alarm)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                TimePicker(picker)
                Text(stringResource(R.string.clock_repeat), style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth())
                DayPicker(days) { days = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        R.string.clock_once to emptySet(),
                        R.string.clock_weekdays to AlarmSchedule.WEEKDAYS,
                        R.string.clock_every_day to AlarmSchedule.EVERY_DAY,
                    ).forEach { (name, set) ->
                        FilterChip(selected = days == set, onClick = { days = set }, label = { Text(stringResource(name), maxLines = 1) })
                    }
                }
                OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.clock_label_optional)) })
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(a.copy(hour = picker.hour, minute = picker.minute, days = days, label = label.trim())) }) {
                Text(stringResource(R.string.clock_save))
            }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = onDelete) { Text(stringResource(R.string.clock_delete), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.clock_cancel)) }
            }
        },
    )
}

/** One toggle per weekday, Monday first. */
@Composable
private fun DayPicker(days: Set<Int>, onChange: (Set<Int>) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        DayOfWeek.entries.forEach { d ->
            val selected = d.value in days
            val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
            val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(bg)
                    .clickable { onChange(if (selected) days - d.value else days + d.value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(d.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = fg, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun daysText(days: Set<Int>): String = when (days) {
    emptySet<Int>() -> stringResource(R.string.clock_once)
    AlarmSchedule.EVERY_DAY -> stringResource(R.string.clock_every_day)
    AlarmSchedule.WEEKDAYS -> stringResource(R.string.clock_weekdays)
    AlarmSchedule.WEEKEND -> stringResource(R.string.clock_weekends)
    else -> days.sorted().joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

@Composable
private fun untilText(ms: Long): String {
    val totalMin = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    val d = totalMin / (24 * 60)
    val h = totalMin / 60 % 24
    val m = totalMin % 60
    return when {
        d > 0 -> stringResource(R.string.clock_d_h, d, h)
        h > 0 -> stringResource(R.string.clock_h_min, h, m)
        else -> stringResource(R.string.clock_min, m)
    }
}

@Composable
private fun formatAlarmTime(hour: Int, minute: Int): String {
    val context = LocalContext.current
    val millis = LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return remember(hour, minute) { DateFormat.getTimeFormat(context).format(Date(millis)) }
}

@Composable
private fun formatTime(millis: Long): String {
    val context = LocalContext.current
    return remember(millis) { DateFormat.getTimeFormat(context).format(Date(millis)) }
}
