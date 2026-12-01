package com.openfocushq.openfocus.ui.clock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.ClockSettings
import com.openfocushq.openfocus.clock.VolumeButtonAction
import com.openfocushq.openfocus.ui.components.SectionHeader
import com.openfocushq.openfocus.ui.components.appContainer

/** Alarm and timer settings: ring duration, volume buttons, fade-in, sounds and notices. */
@Composable
fun ClockSettingsScreen(nav: NavController) {
    val c = appContainer()
    val context = LocalContext.current
    val state by c.clock.state.collectAsState()
    val s = state.settings
    fun set(f: (ClockSettings) -> ClockSettings) = c.clock.updateSettings(f)
    var overlay by remember { mutableStateOf(c.clock.floating.canShow()) }
    LifecycleResumeEffect(Unit) {
        overlay = c.clock.floating.canShow()
        onPauseOrDispose { }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.clock_back)) }
            Text(stringResource(R.string.clock_settings), style = MaterialTheme.typography.titleLarge)
        }
        PermissionHints(fullScreen = true)

        SectionHeader(stringResource(R.string.clock_alarms))
        Card(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                ChoiceRow(
                    stringResource(R.string.clock_snooze_cost), s.snoozeCost, ClockSettings.SNOOZE_COST_CHOICES,
                    label = { if (it == 0) stringResource(R.string.clock_snooze_cost_free) else stringResource(R.string.clock_snooze_cost_n, it) },
                ) { v -> set { it.copy(snoozeCost = v) } }
                HorizontalDivider()
                ChoiceRow(
                    stringResource(R.string.clock_ring_duration), s.ringMinutes, ClockSettings.RING_MINUTE_CHOICES,
                    label = { stringResource(R.string.clock_min, it) },
                ) { v -> set { it.copy(ringMinutes = v) } }
                HorizontalDivider()
                ChoiceRow(
                    stringResource(R.string.clock_volume_buttons), s.volumeButtons, VolumeButtonAction.entries,
                    label = {
                        stringResource(
                            when (it) {
                                VolumeButtonAction.VOLUME -> R.string.clock_volume_buttons_volume
                                VolumeButtonAction.SNOOZE -> R.string.clock_volume_buttons_snooze
                                VolumeButtonAction.DISMISS -> R.string.clock_volume_buttons_stop
                            },
                        )
                    },
                ) { v -> set { it.copy(volumeButtons = v) } }
                HorizontalDivider()
                SwitchRow(stringResource(R.string.clock_gradual_volume), s.gradualVolume, stringResource(R.string.clock_gradual_volume_hint)) { v ->
                    set { it.copy(gradualVolume = v) }
                }
                HorizontalDivider()
                SwitchRow(stringResource(R.string.clock_upcoming_notice), s.upcomingNotice, stringResource(R.string.clock_upcoming_notice_hint)) { v ->
                    set { it.copy(upcomingNotice = v) }
                }
                HorizontalDivider()
                SoundRow(stringResource(R.string.clock_default_alarm_sound), Sound(s.defaultRingtone, s.defaultRingtoneName)) { snd ->
                    set { it.copy(defaultRingtone = snd.uri, defaultRingtoneName = snd.name) }
                }
            }
        }

        SectionHeader(stringResource(R.string.clock_timer))
        Card(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SoundRow(stringResource(R.string.clock_timer_sound), Sound(s.timerRingtone, s.timerRingtoneName)) { snd ->
                    set { it.copy(timerRingtone = snd.uri, timerRingtoneName = snd.name) }
                }
                HorizontalDivider()
                SwitchRow(stringResource(R.string.clock_vibrate), s.timerVibrate) { v -> set { it.copy(timerVibrate = v) } }
            }
        }

        SectionHeader(stringResource(R.string.clock_floating_window))
        Card(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                ValueRow(
                    stringResource(R.string.clock_display_over_apps),
                    stringResource(if (overlay) R.string.clock_allowed else R.string.clock_not_allowed),
                ) { openOverlaySettings(context) }
            }
        }
    }
}
