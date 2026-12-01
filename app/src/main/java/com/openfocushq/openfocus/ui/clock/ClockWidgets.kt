package com.openfocushq.openfocus.ui.clock

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.runtime.derivedStateOf
import kotlin.math.abs
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.Alarm
import com.openfocushq.openfocus.clock.AlarmSchedule
import com.openfocushq.openfocus.ui.components.appContainer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/** Ticks [now] while [active], [periodMs] apart. */
@Composable
internal fun rememberNow(active: Boolean, periodMs: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        now = System.currentTimeMillis()
        while (active) { delay(periodMs); now = System.currentTimeMillis() }
    }
    return now
}

/** Asks for the notification permission (Android 13+) the first time a clock tool is started. */
@Composable
internal fun rememberNotificationAsk(): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return { if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
internal fun ProgressRing(fraction: Float, content: @Composable () -> Unit) {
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

/**
 * A vertical scroll wheel that snaps to one of [values], like the OnePlus clock's pickers.
 * [cyclic] wheels wrap around (59 → 00).
 */
@Composable
internal fun NumberWheel(
    values: List<String>,
    selected: Int,
    onSelected: (Int) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    cyclic: Boolean = true,
    itemHeight: Dp = 48.dp,
    width: Dp = 72.dp,
) {
    val n = values.size
    val repeats = if (cyclic) 2_000 else 1
    val start = if (cyclic) n * (repeats / 2) + selected else selected
    val state = rememberLazyListState(start)
    val center by remember { derivedStateOf { centerIndex(state, start) } }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.filter { !it }.distinctUntilChanged().collect {
            onSelected(centerIndex(state, start) % n)
        }
    }
    Box(
        modifier.width(width).height(itemHeight * 3).semantics {
            contentDescription = description
            stateDescription = values[center % n]
        },
        contentAlignment = Alignment.Center,
    ) {
        // Lines above and below the selected value.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(itemHeight)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        LazyColumn(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
            contentPadding = PaddingValues(vertical = itemHeight),
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(n * repeats) { i ->
                val isCenter = i == center
                Box(Modifier.height(itemHeight).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        values[i % n],
                        fontSize = if (isCenter) 34.sp else 24.sp,
                        fontWeight = if (isCenter) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isCenter) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}

/** The item whose middle is closest to the middle of the wheel. */
private fun centerIndex(state: LazyListState, fallback: Int): Int {
    val info = state.layoutInfo
    val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index ?: fallback
}

/** Warns when alarms can't ring exactly / full screen, with a button to the right system page. */
@Composable
internal fun PermissionHints(fullScreen: Boolean) {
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
internal fun Hint(text: String, action: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onClick) { Text(action) }
        }
    }
}

/** Opens the "display over other apps" page for this app. */
internal fun openOverlaySettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
    }
}

// ---------------------------------------------------------------- Settings rows

/** A tappable row with a title and the current value underneath. */
@Composable
internal fun ValueRow(title: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked, onChange)
    }
}

/** A [ValueRow] that opens a menu of [options]. */
@Composable
internal fun <T> ChoiceRow(title: String, selected: T, options: List<T>, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ValueRow(title, label(selected)) { open = true }
        DropdownMenu(open, { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(label(o)) }, onClick = { onSelect(o); open = false })
            }
        }
    }
}

// ---------------------------------------------------------------- Sounds

/** A picked sound: [uri] null = default alarm sound, [Alarm.SILENT] = none. */
data class Sound(val uri: String?, val name: String)

@Composable
internal fun soundName(uri: String?, name: String): String = when {
    uri == null -> stringResource(R.string.clock_sound_default)
    uri == Alarm.SILENT -> stringResource(R.string.clock_sound_silent)
    name.isNotBlank() -> name
    else -> stringResource(R.string.clock_sound_custom)
}

/**
 * Row that picks a sound: the default alarm sound, one of the phone's alarm/ringtone sounds,
 * an audio file from storage, or silent.
 */
@Composable
internal fun SoundRow(title: String, current: Sound, onPick: (Sound) -> Unit) {
    val context = LocalContext.current
    var choosing by remember { mutableStateOf(false) }
    val systemPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        @Suppress("DEPRECATION")
        val uri = res.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        onPick(
            when {
                uri == null -> Sound(Alarm.SILENT, "")
                uri == Settings.System.DEFAULT_ALARM_ALERT_URI -> Sound(null, "")
                else -> Sound(uri.toString(), runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }.getOrNull().orEmpty())
            },
        )
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Keep access after a reboot, so the alarm can still play it.
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        onPick(Sound(uri.toString(), displayName(context, uri)))
    }
    ValueRow(title, soundName(current.uri, current.name)) { choosing = true }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(title) },
            text = {
                Column {
                    listOf(
                        R.string.clock_sound_default to { onPick(Sound(null, "")) },
                        R.string.clock_sound_phone to {
                            runCatching {
                                systemPicker.launch(
                                    Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                            current.uri?.takeIf { it != Alarm.SILENT }?.let { Uri.parse(it) }),
                                )
                            }
                        },
                        R.string.clock_sound_file to { runCatching { filePicker.launch(arrayOf("audio/*")) } },
                        R.string.clock_sound_silent to { onPick(Sound(Alarm.SILENT, "")) },
                    ).forEach { (name, action) ->
                        Text(
                            stringResource(name),
                            Modifier.fillMaxWidth().clickable { choosing = false; action() }.padding(vertical = 14.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.clock_cancel)) } },
        )
    }
}

private fun displayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()?.substringBeforeLast('.') ?: ""

// ---------------------------------------------------------------- Text helpers

@Composable
internal fun daysText(days: Set<Int>): String = when (days) {
    emptySet<Int>() -> stringResource(R.string.clock_once)
    AlarmSchedule.EVERY_DAY -> stringResource(R.string.clock_every_day)
    AlarmSchedule.WEEKDAYS -> stringResource(R.string.clock_weekdays)
    AlarmSchedule.WEEKEND -> stringResource(R.string.clock_weekends)
    else -> days.sorted().joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

@Composable
internal fun untilText(ms: Long): String {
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

/** Plain-function version of [untilText], for toasts. */
internal fun untilString(context: Context, ms: Long): String {
    val totalMin = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    val d = totalMin / (24 * 60)
    val h = totalMin / 60 % 24
    val m = totalMin % 60
    return when {
        d > 0 -> context.getString(R.string.clock_d_h, d, h)
        h > 0 -> context.getString(R.string.clock_h_min, h, m)
        else -> context.getString(R.string.clock_min, m)
    }
}

@Composable
internal fun formatAlarmTime(hour: Int, minute: Int): String {
    val context = LocalContext.current
    val millis = LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return remember(hour, minute) { DateFormat.getTimeFormat(context).format(Date(millis)) }
}

/** "Mon 07:00", for a skipped or snoozed ring. */
@Composable
internal fun formatDayTime(millis: Long): String {
    val context = LocalContext.current
    return remember(millis) {
        val day = java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).dayOfWeek
            .getDisplayName(TextStyle.SHORT, Locale.getDefault())
        "$day ${DateFormat.getTimeFormat(context).format(Date(millis))}"
    }
}

@Composable
internal fun formatTime(millis: Long): String {
    val context = LocalContext.current
    return remember(millis) { DateFormat.getTimeFormat(context).format(Date(millis)) }
}

/** Hour and minute wheels, with an AM/PM wheel when the phone uses 12-hour time. */
@Composable
internal fun TimeWheels(hour: Int, minute: Int, is24: Boolean, onChange: (Int, Int) -> Unit) {
    val minutes = remember { (0..59).map { "%02d".format(it) } }
    var h by remember { mutableIntStateOf(hour) }
    var m by remember { mutableIntStateOf(minute) }
    fun emit() = onChange(h, m)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (is24) {
            NumberWheel(remember { (0..23).map { "%02d".format(it) } }, h, { h = it; emit() }, stringResource(R.string.clock_hours), width = 88.dp)
        } else {
            // Wheel shows 12, 1, ... 11; index 0 is 12.
            NumberWheel(remember { listOf("12") + (1..11).map { "$it" } }, h % 12, { h = it + if (h >= 12) 12 else 0; emit() },
                stringResource(R.string.clock_hours), width = 88.dp)
        }
        Text(":", style = MaterialTheme.typography.headlineMedium)
        NumberWheel(minutes, m, { m = it; emit() }, stringResource(R.string.clock_minutes), width = 88.dp)
        if (!is24) {
            val ampm = remember { java.text.DateFormatSymbols.getInstance().amPmStrings.toList() }
            NumberWheel(ampm, if (h >= 12) 1 else 0, { h = h % 12 + it * 12; emit() }, stringResource(R.string.clock_am_pm),
                cyclic = false, width = 72.dp)
        }
    }
}

/** One toggle per weekday, Monday first. */
@Composable
internal fun DayPicker(days: Set<Int>, onChange: (Set<Int>) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        DayOfWeek.entries.forEach { d ->
            val selected = d.value in days
            val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
            val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(bg)
                    .clickable { onChange(if (selected) days - d.value else days + d.value) }
                    .semantics {
                        role = Role.Checkbox; this.selected = selected
                        contentDescription = d.getDisplayName(TextStyle.FULL, Locale.getDefault())
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(d.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = fg, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
