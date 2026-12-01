package com.openfocushq.openfocus.clock

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.widget.Toast
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.OpenFocusApp
import com.openfocushq.openfocus.notifications.Notifications

/**
 * Foreground service that rings an alarm or a finished timer: loops the chosen sound at alarm
 * volume (optionally fading in), vibrates and shows the full-screen [RingActivity]. Stops on
 * Dismiss/Snooze, or after the ring duration from [ClockSettings], when an alarm snoozes itself if
 * it still can.
 */
class RingService : Service() {
    private var player: MediaPlayer? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    private var rampStartedAt = 0L
    private val autoSilence = Runnable {
        val r = clock.ringing.value
        when {
            r?.kind == RingKind.ALARM && r.canSnooze -> snooze(r, auto = true)
            r?.kind == RingKind.ALARM -> ignored(r) // rang out with no snoozes left: nobody got up
            else -> dismiss()
        }
    }
    private val ramp = object : Runnable {
        override fun run() {
            val p = player ?: return
            val f = ((System.currentTimeMillis() - rampStartedAt).toFloat() / ClockSettings.RAMP_MS).coerceIn(MIN_VOLUME, 1f)
            runCatching { p.setVolume(f, f) }
            if (f < 1f) handler.postDelayed(this, RAMP_STEP_MS)
        }
    }

    private val container get() = (application as OpenFocusApp).container
    private val clock get() = container.clock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RING -> {
                val r = Ringing(
                    kind = runCatching { RingKind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "") }.getOrDefault(RingKind.ALARM),
                    alarmId = intent.getStringExtra(EXTRA_ALARM_ID),
                    label = intent.getStringExtra(EXTRA_LABEL).orEmpty(),
                    ringtone = intent.getStringExtra(EXTRA_RINGTONE),
                    vibrate = intent.getBooleanExtra(EXTRA_VIBRATE, true),
                    canSnooze = intent.getBooleanExtra(EXTRA_CAN_SNOOZE, true),
                    snoozeMinutes = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, Alarm.DEFAULT_SNOOZE_MINUTES),
                    snoozeCost = intent.getIntExtra(EXTRA_SNOOZE_COST, 0),
                    type = runCatching { AlarmType.valueOf(intent.getStringExtra(EXTRA_TYPE) ?: "") }.getOrDefault(AlarmType.REGULAR),
                )
                ServiceCompat.startForeground(
                    this, Notifications.RING_ID, Notifications.ringing(this, r),
                    if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
                )
                // A new ring replaces one still going: the old alarm counts as dismissed.
                clock.ringing.value?.let { if (it != r) clock.onRingDismissed(it) }
                clock.setRinging(r)
                startAlert(r)
                handler.removeCallbacks(autoSilence)
                handler.postDelayed(autoSilence, clock.value.settings.ringMinutes * 60_000L)
            }
            ACTION_SNOOZE -> clock.ringing.value?.let { snooze(it) } ?: finish()
            ACTION_ADD_MINUTE -> {
                clock.timerStart(60_000, clock.ringing.value?.label ?: "")
                finish()
            }
            else -> dismiss() // ACTION_DISMISS, or a stale intent after the process restarted
        }
        return START_NOT_STICKY
    }

    /**
     * Snoozes [r]. Snoozing costs coins: if the hero can't pay (or no snoozes are left), a tap keeps
     * the alarm ringing with a note, while the automatic snooze at the end of the ring stops it.
     */
    private fun snooze(r: Ringing, auto: Boolean = false) {
        if (r.kind == RingKind.TIMER) {
            clock.timerStart(60_000, r.label)
            finish()
            return
        }
        val id = r.alarmId ?: return dismiss()
        container.appScope.launch {
            val snoozed = container.clockRewards.snooze(id)
            withContext(Dispatchers.Main) {
                when {
                    snoozed -> finish()
                    auto -> ignored(r)
                    else -> Toast.makeText(this@RingService, getString(R.string.clock_cant_afford_snooze, r.snoozeCost), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun dismiss() {
        clock.ringing.value?.let { r ->
            container.appScope.launch {
                // Streak and reward first, before the snooze count resets.
                val message = container.clockRewards.dismissed(r)
                clock.onRingDismissed(r)
                // The app may not be open to show the usual snackbar.
                if (message != null) withContext(Dispatchers.Main) { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
            }
        }
        finish()
    }

    /** The alarm went quiet without anyone stopping it: a miss for its streak. */
    private fun ignored(r: Ringing) {
        container.clockRewards.ignored(r)
        clock.onRingDismissed(r)
        finish()
    }

    private fun startAlert(r: Ringing) {
        stopAlert()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        if (r.ringtone != Alarm.SILENT) playSound(r.ringtone, attrs)
        if (r.vibrate) {
            vibrator = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            runCatching {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 700), 0), attrs)
            }
        }
    }

    private fun playSound(chosen: String?, attrs: AudioAttributes) {
        val fallback = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        // A chosen file may have been deleted or lost its permission; fall back to the default sound.
        val candidates = listOfNotNull(chosen?.let { Uri.parse(it) }, fallback).distinct()
        for (uri in candidates) {
            player = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    setDataSource(this@RingService, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }.getOrNull()
            if (player != null) break
        }
        val p = player
        if (p != null) {
            if (clock.value.settings.gradualVolume) {
                rampStartedAt = System.currentTimeMillis()
                p.setVolume(MIN_VOLUME, MIN_VOLUME)
                handler.postDelayed(ramp, RAMP_STEP_MS)
            }
            return
        }
        val uri = candidates.lastOrNull() ?: return
        ringtone = runCatching {
            RingtoneManager.getRingtone(this, uri)?.apply {
                audioAttributes = attrs
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }.getOrNull()
    }

    private fun stopAlert() {
        handler.removeCallbacks(ramp)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        ringtone?.let { runCatching { it.stop() } }
        ringtone = null
        vibrator?.let { runCatching { it.cancel() } }
        vibrator = null
    }

    private fun finish() {
        stopAlert()
        handler.removeCallbacks(autoSilence)
        clock.setRinging(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopAlert()
        handler.removeCallbacks(autoSilence)
        clock.setRinging(null)
        super.onDestroy()
    }

    companion object {
        const val ACTION_RING = "com.openfocushq.openfocus.clock.RING"
        const val ACTION_DISMISS = "com.openfocushq.openfocus.clock.DISMISS"
        const val ACTION_SNOOZE = "com.openfocushq.openfocus.clock.SNOOZE"
        const val ACTION_ADD_MINUTE = "com.openfocushq.openfocus.clock.ADD_MINUTE"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_ALARM_ID = "alarmId"
        private const val EXTRA_LABEL = "label"
        private const val EXTRA_RINGTONE = "ringtone"
        private const val EXTRA_VIBRATE = "vibrate"
        private const val EXTRA_CAN_SNOOZE = "canSnooze"
        private const val EXTRA_SNOOZE_MINUTES = "snoozeMinutes"
        private const val EXTRA_SNOOZE_COST = "snoozeCost"
        private const val EXTRA_TYPE = "type"
        private const val MIN_VOLUME = 0.05f
        private const val RAMP_STEP_MS = 1_000L

        fun ringIntent(context: Context, r: Ringing): Intent =
            Intent(context, RingService::class.java).setAction(ACTION_RING)
                .putExtra(EXTRA_KIND, r.kind.name).putExtra(EXTRA_ALARM_ID, r.alarmId).putExtra(EXTRA_LABEL, r.label)
                .putExtra(EXTRA_RINGTONE, r.ringtone).putExtra(EXTRA_VIBRATE, r.vibrate)
                .putExtra(EXTRA_CAN_SNOOZE, r.canSnooze).putExtra(EXTRA_SNOOZE_MINUTES, r.snoozeMinutes)
                .putExtra(EXTRA_SNOOZE_COST, r.snoozeCost).putExtra(EXTRA_TYPE, r.type.name)

        fun actionIntent(context: Context, action: String): Intent = Intent(context, RingService::class.java).setAction(action)
    }
}
