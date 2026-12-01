package com.openfocushq.openfocus.ui.clock

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.Alarm
import com.openfocushq.openfocus.clock.AlarmSchedule
import com.openfocushq.openfocus.clock.AlarmType
import com.openfocushq.openfocus.clock.ClockState
import com.openfocushq.openfocus.clock.StreakState
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import com.openfocushq.openfocus.clock.ClockTool
import com.openfocushq.openfocus.clock.StopwatchState
import com.openfocushq.openfocus.clock.TimerPreset
import com.openfocushq.openfocus.clock.TimerState
import com.openfocushq.openfocus.clock.formatDuration
import com.openfocushq.openfocus.ui.components.SectionHeader
import com.openfocushq.openfocus.ui.components.appContainer
import com.openfocushq.openfocus.ui.theme.NumberStyle
import com.openfocushq.openfocus.ui.theme.Success

/** The Clock tab: alarms, stopwatch, timer and bedtime, in the OnePlus clock's order. */
@Composable
fun ClockScreen(nav: NavController) {
    val c = appContainer()
    val tool by c.clock.tool.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.clock_title), style = MaterialTheme.typography.headlineMedium)
        ClockTabs(tool) { c.clock.tool.value = it }
        when (tool) {
            ClockTool.ALARMS -> AlarmsPanel(nav)
            ClockTool.STOPWATCH -> StopwatchPanel()
            ClockTool.TIMER -> TimerPanel()
            ClockTool.BEDTIME -> BedtimePanel()
        }
    }
}

@Composable
fun ClockTabs(selected: ClockTool, onSelect: (ClockTool) -> Unit) {
    val labels = mapOf(
        ClockTool.ALARMS to R.string.clock_alarms,
        ClockTool.STOPWATCH to R.string.clock_stopwatch,
        ClockTool.TIMER to R.string.clock_timer,
        ClockTool.BEDTIME to R.string.clock_bedtime,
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

/** Icon button that pops the timer or stopwatch out into a floating window over other apps. */
@Composable
private fun FloatingButton(tool: ClockTool) {
    val c = appContainer()
    val context = LocalContext.current
    val showing by c.clock.floating.showing.collectAsState()
    var explain by remember { mutableStateOf(false) }
    IconButton(onClick = {
        when {
            showing == tool -> c.clock.floating.hide()
            c.clock.floating.canShow() -> c.clock.floating.show(tool)
            else -> explain = true
        }
    }) {
        Icon(
            Icons.Filled.PictureInPicture, stringResource(R.string.clock_floating_window),
            tint = if (showing == tool) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (explain) {
        AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text(stringResource(R.string.clock_floating_window)) },
            text = { Text(stringResource(R.string.clock_floating_permission)) },
            confirmButton = { TextButton(onClick = { explain = false; openOverlaySettings(context) }) { Text(stringResource(R.string.clock_allow)) } },
            dismissButton = { TextButton(onClick = { explain = false }) { Text(stringResource(R.string.clock_cancel)) } },
        )
    }
}

// ---------------------------------------------------------------- Timer

@Composable
fun TimerPanel() {
    val c = appContainer()
    val state by c.clock.state.collectAsState()
    val t = state.timer
    val askNotifications = rememberNotificationAsk()
    PermissionHints(fullScreen = true)
    if (t.idle) {
        TimerSetup(
            t, state.presets,
            onStart = { duration, label -> askNotifications(); c.clock.timerStart(duration, label) },
            onStartPreset = { p -> askNotifications(); c.clock.startPreset(p) },
        )
    } else {
        RunningTimer(t)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerSetup(t: TimerState, presets: List<TimerPreset>, onStart: (Long, String) -> Unit, onStartPreset: (TimerPreset) -> Unit) {
    val total = t.durationMs / 1000
    var h by remember { mutableIntStateOf((total / 3600).toInt()) }
    var m by remember { mutableIntStateOf((total / 60 % 60).toInt()) }
    var s by remember { mutableIntStateOf((total % 60).toInt()) }
    var editing by remember { mutableStateOf<TimerPreset?>(null) }
    var adding by remember { mutableStateOf(false) }
    val ms = (h * 3600L + m * 60L + s) * 1000L
    val two = remember { (0..59).map { "%02d".format(it) } }
    Card(shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                LabeledWheel(stringResource(R.string.clock_hours)) {
                    NumberWheel(two.take(24), h, { h = it }, stringResource(R.string.clock_hours))
                }
                Text(":", fontSize = 30.sp, modifier = Modifier.padding(horizontal = 4.dp))
                LabeledWheel(stringResource(R.string.clock_minutes)) {
                    NumberWheel(two, m, { m = it }, stringResource(R.string.clock_minutes))
                }
                Text(":", fontSize = 30.sp, modifier = Modifier.padding(horizontal = 4.dp))
                LabeledWheel(stringResource(R.string.clock_seconds)) {
                    NumberWheel(two, s, { s = it }, stringResource(R.string.clock_seconds))
                }
            }
            Button(onClick = { onStart(ms, "") }, enabled = ms > 0, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.clock_start))
            }
        }
    }
    SectionHeader(stringResource(R.string.clock_common_timers)) {
        TextButton(onClick = { adding = true }) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.add))
        }
    }
    Text(stringResource(R.string.clock_common_timers_hint), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { p -> PresetCard(p, onClick = { onStartPreset(p) }, onLongClick = { editing = p }) }
    }
    if (adding) PresetEditor(null, ms.takeIf { it > 0 } ?: 5 * 60_000L) { adding = false }
    editing?.let { p -> PresetEditor(p, p.durationMs) { editing = null } }
}

@Composable
private fun LabeledWheel(label: String, wheel: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        wheel()
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetCard(p: TimerPreset, onClick: () -> Unit, onLongClick: () -> Unit) {
    Card(
        Modifier.widthIn(min = 100.dp).combinedClickable(
            onClickLabel = stringResource(R.string.clock_start), onClick = onClick,
            onLongClickLabel = stringResource(R.string.clock_edit), onLongClick = onLongClick,
        ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(formatDuration(p.durationMs), style = MaterialTheme.typography.titleLarge)
            Text(p.name.ifBlank { stringResource(R.string.clock_timer) }, style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.habitId != null) {
                Text(stringResource(R.string.clock_ticks_habit), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** Add ([preset] null) or edit a common timer. */
@Composable
private fun PresetEditor(preset: TimerPreset?, initialMs: Long, onDone: () -> Unit) {
    val c = appContainer()
    val total = initialMs / 1000
    var h by remember { mutableIntStateOf((total / 3600).toInt()) }
    var m by remember { mutableIntStateOf((total / 60 % 60).toInt()) }
    var s by remember { mutableIntStateOf((total % 60).toInt()) }
    var name by remember { mutableStateOf(preset?.name ?: "") }
    var habitId by remember { mutableStateOf(preset?.habitId) }
    val habits by remember { c.habits.observeStates() }.collectAsState(initial = emptyList())
    val buildHabits = habits.filter { !it.isBreak }.map { it.habit }
    val ms = (h * 3600L + m * 60L + s) * 1000L
    val two = remember { (0..59).map { "%02d".format(it) } }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(if (preset == null) R.string.clock_new_common_timer else R.string.clock_edit_common_timer)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumberWheel(two.take(24), h, { h = it }, stringResource(R.string.clock_hours), width = 60.dp)
                    Text(":", fontSize = 26.sp)
                    NumberWheel(two, m, { m = it }, stringResource(R.string.clock_minutes), width = 60.dp)
                    Text(":", fontSize = 26.sp)
                    NumberWheel(two, s, { s = it }, stringResource(R.string.clock_seconds), width = 60.dp)
                }
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.clock_name)) })
                if (buildHabits.isNotEmpty()) {
                    // Finishing this timer checks the habit off for today (and earns its XP).
                    ChoiceRow(
                        stringResource(R.string.clock_counts_towards_habit), habitId, listOf<String?>(null) + buildHabits.map { it.id },
                        label = { id -> buildHabits.firstOrNull { it.id == id }?.title ?: stringResource(R.string.clock_no_habit) },
                    ) { habitId = it }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ms > 0, onClick = {
                c.clock.savePreset(preset?.copy(name = name.trim(), durationMs = ms, habitId = habitId) ?: c.clock.newPreset(name, ms).copy(habitId = habitId))
                onDone()
            }) { Text(stringResource(R.string.clock_save)) }
        },
        dismissButton = {
            Row {
                if (preset != null) {
                    TextButton(onClick = { c.clock.deletePreset(preset.id); onDone() }) {
                        Text(stringResource(R.string.clock_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDone) { Text(stringResource(R.string.clock_cancel)) }
            }
        },
    )
}

@Composable
private fun RunningTimer(t: TimerState) {
    val c = appContainer()
    val now = rememberNow(t.running, 200)
    val left = t.remaining(now)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FloatingButton(ClockTool.TIMER)
        }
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
        if (!sw.idle) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { FloatingButton(ClockTool.STOPWATCH) }
        }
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
private fun LapRow(n: Int, split: Long, total: Long, color: Color?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp)) {
        val c = color ?: MaterialTheme.colorScheme.onSurface
        Text(stringResource(R.string.clock_lap_n, n), Modifier.weight(1f), color = c)
        Text(formatDuration(split, hundredths = true), Modifier.weight(1f), textAlign = TextAlign.End, color = c)
        Text(formatDuration(total, hundredths = true), Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- Alarms

/**
 * The alarm list. Tap an alarm to edit it; long-press to start selecting, then delete several
 * at once (or select all).
 */
@Composable
fun AlarmsPanel(nav: NavController, initialSelection: Set<String> = emptySet()) {
    val c = appContainer()
    val state by c.clock.state.collectAsState()
    val now = rememberNow(true, 30_000)
    val askNotifications = rememberNotificationAsk()
    var picked by remember { mutableStateOf(initialSelection) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Ignore ids that no longer exist (e.g. deleted from a notification meanwhile).
    val alarms = c.clock.userAlarms(state)
    val ids = alarms.map { it.id }.toSet()
    val selected = picked intersect ids
    val selecting = selected.isNotEmpty()

    BackHandler(enabled = selecting) { picked = emptySet() }

    if (selecting) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { picked = emptySet() }) { Icon(Icons.Filled.Close, stringResource(R.string.clock_cancel)) }
            Text(pluralStringResource(R.plurals.clock_n_selected, selected.size, selected.size),
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            val all = selected.size == alarms.size
            TextButton(onClick = { picked = if (all) emptySet() else ids }) {
                Icon(Icons.Filled.SelectAll, null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(if (all) R.string.clock_select_none else R.string.clock_select_all))
            }
            IconButton(onClick = { confirmDelete = true }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.clock_delete), tint = MaterialTheme.colorScheme.error)
            }
        }
    } else {
        PermissionHints(fullScreen = state.alarms.any { it.enabled })
        BedtimeSummary(state, now) { c.clock.tool.value = ClockTool.BEDTIME }
        val next = remember(state, now) { c.clock.nextAlarm(state) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (next == null) stringResource(R.string.clock_no_alarms_on)
                else stringResource(R.string.clock_next_alarm_in, untilText(next.second - now)),
                Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = { nav.navigate("clock_settings") }) {
                Icon(Icons.Filled.Settings, stringResource(R.string.clock_settings))
            }
        }
        SectionHeader(stringResource(R.string.clock_alarms)) {
            AddAlarmButton(nav)
        }
        StreakRow(state, alarms)
        if (alarms.isEmpty()) {
            Text(stringResource(R.string.clock_alarms_empty), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(stringResource(R.string.clock_long_press_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    alarms.forEach { a ->
        AlarmCard(
            a, now, selecting = selecting, isSelected = a.id in selected,
            onClick = {
                if (selecting) picked = if (a.id in selected) selected - a.id else selected + a.id
                else nav.navigate("alarm_edit/${a.id}")
            },
            onLongClick = { picked = selected + a.id },
            onToggle = { on ->
                if (on) askNotifications()
                c.clock.setAlarmEnabled(a.id, on)
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(pluralStringResource(R.plurals.clock_delete_n_alarms, selected.size, selected.size)) },
            confirmButton = {
                TextButton(onClick = {
                    c.clock.deleteAlarms(selected)
                    picked = emptySet()
                    confirmDelete = false
                }) { Text(stringResource(R.string.clock_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.clock_cancel)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlarmCard(
    a: Alarm, now: Long, selecting: Boolean, isSelected: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, onToggle: (Boolean) -> Unit,
) {
    val snoozed = a.snoozedUntil?.takeIf { it > now }
    val on = a.enabled || snoozed != null
    Card(
        Modifier.fillMaxWidth().combinedClickable(
            onClick = onClick, onLongClick = onLongClick,
            onLongClickLabel = stringResource(R.string.clock_select),
            role = if (selecting) Role.Checkbox else Role.Button,
        ),
        shape = RoundedCornerShape(20.dp),
        colors = if (isSelected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                Checkbox(isSelected, onCheckedChange = null)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    formatAlarmTime(a.hour, a.minute), style = NumberStyle.copy(fontSize = 40.sp),
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                )
                val typeName = if (a.type != AlarmType.REGULAR) stringResource(AlarmTypeUi.name(a.type)) else null
                val parts = listOfNotNull(a.label.takeIf { it.isNotBlank() } ?: typeName, daysText(a.days))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (a.type != AlarmType.REGULAR) {
                        Icon(AlarmTypeUi.icon(a.type), typeName, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                when {
                    snoozed != null -> StatusLine(Icons.Filled.Snooze, stringResource(R.string.clock_snoozed_until, formatTime(snoozed)))
                    a.enabled && a.skipAt != null && a.skipAt > now ->
                        StatusLine(Icons.Filled.SkipNext, stringResource(R.string.clock_skipping, formatDayTime(a.skipAt)))
                    a.enabled -> AlarmSchedule.nextTrigger(a, now)?.let {
                        Text(stringResource(R.string.clock_rings_in, untilText(it - now)), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (!selecting) Switch(on, onToggle)
        }
    }
}

@Composable
private fun StatusLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
}

/** "Add alarm" opens a menu of the predefined types, plus a plain alarm. */
@Composable
private fun AddAlarmButton(nav: NavController) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.clock_add_alarm))
        }
        DropdownMenu(open, { open = false }) {
            (AlarmType.TRACKED + AlarmType.REGULAR).forEach { t ->
                DropdownMenuItem(
                    leadingIcon = { Icon(AlarmTypeUi.icon(t), null) },
                    text = { Text(stringResource(if (t == AlarmType.REGULAR) R.string.clock_custom_alarm else AlarmTypeUi.name(t))) },
                    onClick = { open = false; nav.navigate("alarm_edit/new:${t.name}") },
                )
            }
        }
    }
}

/** Streak chips for each type that has an alarm or a streak history. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StreakRow(
    state: ClockState, alarms: List<com.openfocushq.openfocus.clock.Alarm>,
    types: List<AlarmType> = AlarmType.TRACKED, showAll: Boolean = false,
) {
    val c = appContainer()
    val shown = types.filter { t -> showAll || alarms.any { it.type == t } || c.clock.streak(t, state).best > 0 }
    if (shown.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { t -> StreakChip(t, c.clock.streak(t, state)) }
    }
}

/** "☀ Wake up · 🔥 5 days · best 12". */
@Composable
internal fun StreakChip(type: AlarmType, s: StreakState) {
    val name = stringResource(AlarmTypeUi.name(type))
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (s.current > 0) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AlarmTypeUi.icon(type), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Column {
                Text(name, style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.LocalFireDepartment, null, Modifier.size(16.dp),
                        tint = if (s.current > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                    )
                    Text(
                        pluralStringResource(R.plurals.clock_streak_days, s.current, s.current) +
                            if (s.best > s.current) " · " + stringResource(R.string.clock_streak_best, s.best) else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
