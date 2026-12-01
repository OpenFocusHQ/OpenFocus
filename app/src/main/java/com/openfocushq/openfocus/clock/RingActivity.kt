package com.openfocushq.openfocus.clock

import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import android.view.KeyEvent
import kotlin.math.roundToInt
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.openfocushq.openfocus.OpenFocusApp
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.ui.clock.AlarmTypeUi
import com.openfocushq.openfocus.ui.theme.OpenFocusTheme
import java.util.Date

/** Full-screen "alarm is ringing" screen, shown over the lock screen. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        val container = (application as OpenFocusApp).container
        val clock = container.clock
        setContent {
            OpenFocusTheme {
                val ringing by clock.ringing.collectAsState()
                val profile by remember { container.db.profileDao().observe() }.collectAsState(initial = null)
                coins = profile?.coins
                // Dismissed from the notification (or auto-silenced): nothing left to show.
                LaunchedEffect(ringing) { if (ringing == null) finish() }
                ringing?.let { r ->
                    RingContent(
                        r, coins, clock.streak(r.type).current,
                        onDismiss = { send(RingService.ACTION_DISMISS) },
                        onSnooze = { send(if (r.kind == RingKind.TIMER) RingService.ACTION_ADD_MINUTE else RingService.ACTION_SNOOZE) },
                    )
                }
            }
        }
    }

    /** The hero's coins, for showing whether a paid snooze is affordable (null while loading). */
    private var coins: Long? = null

    private fun affordable(r: Ringing) = r.snoozeCost <= 0 || (coins ?: 0) >= r.snoozeCost

    private fun send(action: String) {
        startService(RingService.actionIntent(this, action))
        finish()
    }

    /** Volume keys snooze or stop the alarm if the user chose that in clock settings. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(keyCode, event)
        val c = (application as OpenFocusApp).container.clock
        val r = c.ringing.value ?: return super.onKeyDown(keyCode, event)
        when (c.value.settings.volumeButtons) {
            VolumeButtonAction.VOLUME -> return super.onKeyDown(keyCode, event)
            VolumeButtonAction.DISMISS -> send(RingService.ACTION_DISMISS)
            VolumeButtonAction.SNOOZE -> send(
                when {
                    r.kind == RingKind.TIMER -> RingService.ACTION_DISMISS
                    r.canSnooze && affordable(r) -> RingService.ACTION_SNOOZE
                    // Can't snooze (or pay for it): let the keys change the volume rather than stop the alarm.
                    else -> return super.onKeyDown(keyCode, event)
                },
            )
        }
        return true
    }
}

@Composable
fun RingContent(r: Ringing, coins: Long?, streak: Int = 0, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val timeFormat = remember { DateFormat.getTimeFormat(context) }
    val timer = r.kind == RingKind.TIMER
    val onColor = MaterialTheme.colorScheme.onPrimaryContainer
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Icon(if (timer) Icons.Filled.HourglassBottom else AlarmTypeUi.icon(r.type), null, Modifier.padding(bottom = 16.dp), tint = onColor)
            Text(timeFormat.format(Date(now)), fontSize = 64.sp, fontWeight = FontWeight.Light, color = onColor)
            Spacer(Modifier.height(8.dp))
            Text(
                r.label.ifBlank {
                    stringResource(
                        when {
                            timer -> R.string.clock_times_up
                            r.type != AlarmType.REGULAR -> AlarmTypeUi.name(r.type)
                            else -> R.string.clock_alarm
                        },
                    )
                },
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, color = onColor,
            )
            if (timer && r.label.isNotBlank()) {
                Text(stringResource(R.string.clock_times_up), style = MaterialTheme.typography.bodyLarge, color = onColor)
            }
            Spacer(Modifier.weight(1f))
            if (r.canSnooze) {
                val paid = !timer && r.snoozeCost > 0
                val canPay = !paid || coins == null || coins >= r.snoozeCost
                Button(onClick = onSnooze, enabled = canPay, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(
                        when {
                            timer -> stringResource(R.string.clock_plus_one_minute)
                            paid -> stringResource(R.string.clock_snooze_n_cost, r.snoozeMinutes, r.snoozeCost)
                            else -> stringResource(R.string.clock_snooze_n, r.snoozeMinutes)
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (paid && coins != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(if (canPay) R.string.clock_you_have_coins else R.string.clock_not_enough_coins, coins),
                        style = MaterialTheme.typography.bodyMedium, color = onColor, textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
            if (!timer && r.type.tracked) {
                // Remind what's at stake before they decide.
                Text(
                    if (streak > 0) stringResource(R.string.clock_ring_streak, streak) else stringResource(R.string.clock_ring_streak_start),
                    style = MaterialTheme.typography.titleMedium, color = onColor, textAlign = TextAlign.Center,
                )
                if (r.type.snoozeBreaksStreak && r.canSnooze) {
                    Text(stringResource(R.string.clock_ring_snooze_breaks), style = MaterialTheme.typography.bodySmall,
                        color = onColor, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(16.dp))
            }
            SwipeUpToStop(
                when {
                    timer -> stringResource(R.string.clock_swipe_up_to_stop_timer)
                    r.type != AlarmType.REGULAR -> stringResource(R.string.clock_swipe_up_to, stringResource(AlarmTypeUi.doneLabel(r.type)))
                    else -> stringResource(R.string.clock_swipe_up_to_stop)
                },
                onDismiss,
            )
        }
    }
}

/** A handle you drag upwards to stop the ring. TalkBack users get it as a single action. */
@Composable
private fun SwipeUpToStop(text: String, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val threshold = with(density) { 120.dp.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    val onColor = MaterialTheme.colorScheme.onPrimaryContainer
    Column(
        Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, offset.roundToInt()) }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { d -> offset = (offset + d).coerceIn(-threshold * 1.5f, 0f) },
                onDragStopped = { if (offset <= -threshold) onDismiss() else offset = 0f },
            )
            .semantics(mergeDescendants = true) { onClick(text) { onDismiss(); true } },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.KeyboardDoubleArrowUp, null, tint = onColor, modifier = Modifier.size(40.dp))
        Box(
            Modifier.size(72.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.AlarmOff, null, tint = MaterialTheme.colorScheme.onPrimary)
        }
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = onColor.copy(alpha = 1f - (-offset / threshold).coerceIn(0f, 0.7f)))
    }
}
