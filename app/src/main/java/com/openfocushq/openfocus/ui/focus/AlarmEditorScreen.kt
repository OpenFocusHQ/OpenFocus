package com.openfocushq.openfocus.ui.focus

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.Alarm
import com.openfocushq.openfocus.clock.AlarmSchedule
import com.openfocushq.openfocus.ui.components.appContainer
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Add (`id` null) or edit an alarm: time wheels, repeat, label, sound, vibration and snooze. */
@Composable
fun AlarmEditorScreen(nav: NavController, id: String?) {
    val c = appContainer()
    val context = LocalContext.current
    val existing = remember(id) { id?.let { c.clock.alarm(it) } }
    val original = remember(id) {
        existing ?: java.time.LocalTime.now().plusHours(1).let { c.clock.newAlarm(it.hour, 0) }
    }
    var a by remember(id) { mutableStateOf(original) }
    val is24 = remember { DateFormat.is24HourFormat(context) }
    val now = rememberNow(true, 30_000)
    val askNotifications = rememberNotificationAsk()

    fun save() {
        askNotifications()
        val toSave = a.copy(
            enabled = true, snoozedUntil = null, snoozeCount = 0, label = a.label.trim(),
            deleteAfterRing = a.deleteAfterRing && !a.repeats,
            // A changed time or repeat makes any skipped ring meaningless.
            skipAt = a.skipAt.takeIf { a.hour == original.hour && a.minute == original.minute && a.days == original.days },
        )
        c.clock.saveAlarm(toSave)
        AlarmSchedule.nextFire(toSave, System.currentTimeMillis())?.let {
            Toast.makeText(context, context.getString(R.string.clock_alarm_set_in, untilString(context, it - System.currentTimeMillis())), Toast.LENGTH_SHORT).show()
        }
        nav.popBackStack()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.Filled.Close, stringResource(R.string.clock_cancel)) }
            Text(stringResource(if (existing == null) R.string.clock_new_alarm else R.string.clock_edit_alarm),
                Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = ::save) { Icon(Icons.Filled.Check, stringResource(R.string.clock_save), tint = MaterialTheme.colorScheme.primary) }
        }

        TimeWheels(a.hour, a.minute, is24) { h, m -> a = a.copy(hour = h, minute = m) }
        AlarmSchedule.nextTrigger(a.copy(enabled = true, skipAt = null), now)?.let {
            Text(stringResource(R.string.clock_rings_in, untilText(it - now)), Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }

        Card(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.clock_repeat), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 8.dp))
                DayPicker(a.days) { a = a.copy(days = it) }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        R.string.clock_once to emptySet(),
                        R.string.clock_weekdays to AlarmSchedule.WEEKDAYS,
                        R.string.clock_every_day to AlarmSchedule.EVERY_DAY,
                    ).forEach { (name, set) ->
                        FilterChip(selected = a.days == set, onClick = { a = a.copy(days = set) }, label = { Text(stringResource(name), maxLines = 1) })
                    }
                }
                HorizontalDivider()
                OutlinedTextField(a.label, { a = a.copy(label = it) }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true,
                    label = { Text(stringResource(R.string.clock_label_optional)) })
                HorizontalDivider()
                SoundRow(stringResource(R.string.clock_ringtone), Sound(a.ringtone, a.ringtoneName)) {
                    a = a.copy(ringtone = it.uri, ringtoneName = it.name)
                }
                HorizontalDivider()
                SwitchRow(stringResource(R.string.clock_vibrate), a.vibrate) { a = a.copy(vibrate = it) }
                HorizontalDivider()
                ChoiceRow(
                    stringResource(R.string.clock_snooze_interval), a.snoozeMinutes, Alarm.SNOOZE_MINUTE_CHOICES,
                    label = { if (it == 0) stringResource(R.string.clock_off) else stringResource(R.string.clock_min, it) },
                ) { a = a.copy(snoozeMinutes = it) }
                if (a.snoozeMinutes > 0) {
                    HorizontalDivider()
                    ChoiceRow(
                        stringResource(R.string.clock_snooze_times), a.snoozeTimes, Alarm.SNOOZE_TIMES_CHOICES,
                        label = { pluralStringResource(R.plurals.clock_n_times, it, it) },
                    ) { a = a.copy(snoozeTimes = it) }
                }
                if (!a.repeats) {
                    HorizontalDivider()
                    SwitchRow(stringResource(R.string.clock_delete_after_ringing), a.deleteAfterRing,
                        stringResource(R.string.clock_delete_after_ringing_hint)) { a = a.copy(deleteAfterRing = it) }
                }
            }
        }

        // Skipping only makes sense for a saved, repeating alarm that's switched on.
        if (existing != null && existing.repeats && existing.enabled && a.days == existing.days &&
            a.hour == existing.hour && a.minute == existing.minute
        ) {
            val skipped = a.skipAt?.takeIf { it > now }
            val next = AlarmSchedule.nextTrigger(a.copy(skipAt = null), now)
            Card(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    SwitchRow(
                        stringResource(R.string.clock_skip_next),
                        skipped != null,
                        (skipped ?: next)?.let { stringResource(R.string.clock_skip_next_hint, formatDayTime(it)) },
                    ) { on -> a = if (on) AlarmSchedule.skipNext(a, now) else a.copy(skipAt = null) }
                }
            }
        }

        if (existing != null) {
            OutlinedButton(
                onClick = { c.clock.deleteAlarm(existing.id); nav.popBackStack() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text(stringResource(R.string.clock_delete_alarm), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Hour and minute wheels, with an AM/PM wheel when the phone uses 12-hour time. */
@Composable
private fun TimeWheels(hour: Int, minute: Int, is24: Boolean, onChange: (Int, Int) -> Unit) {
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
private fun DayPicker(days: Set<Int>, onChange: (Set<Int>) -> Unit) {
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
