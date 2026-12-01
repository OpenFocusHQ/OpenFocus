package com.openfocushq.openfocus.clock

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ServiceCompat
import com.openfocushq.openfocus.OpenFocusApp
import com.openfocushq.openfocus.notifications.Notifications

/**
 * Foreground service that rings an alarm or a finished timer: loops the alarm sound, vibrates and
 * shows the full-screen [RingActivity]. Stops on Dismiss/Snooze, or by itself after [AUTO_SILENCE_MS].
 */
class RingService : Service() {
    private var player: MediaPlayer? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autoSilence = Runnable { finish() }

    private val clock get() = (application as OpenFocusApp).container.clock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RING -> {
                val r = Ringing(
                    kind = runCatching { RingKind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "") }.getOrDefault(RingKind.ALARM),
                    alarmId = intent.getStringExtra(EXTRA_ALARM_ID),
                    label = intent.getStringExtra(EXTRA_LABEL).orEmpty(),
                )
                ServiceCompat.startForeground(
                    this, Notifications.RING_ID, Notifications.ringing(this, r),
                    if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
                )
                clock.setRinging(r)
                startAlert()
                handler.removeCallbacks(autoSilence)
                handler.postDelayed(autoSilence, AUTO_SILENCE_MS)
            }
            ACTION_SNOOZE -> {
                clock.ringing.value?.alarmId?.let { clock.snooze(it) }
                finish()
            }
            ACTION_ADD_MINUTE -> {
                clock.timerStart(60_000, clock.ringing.value?.label ?: "")
                finish()
            }
            else -> finish() // ACTION_DISMISS, or a stale intent after the process restarted
        }
        return START_NOT_STICKY
    }

    private fun startAlert() {
        stopAlert()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = uri?.let {
            runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    setDataSource(this@RingService, it)
                    isLooping = true
                    prepare()
                    start()
                }
            }.getOrNull()
        }
        if (player == null && uri != null) {
            ringtone = runCatching {
                RingtoneManager.getRingtone(this, uri)?.apply {
                    audioAttributes = attrs
                    if (Build.VERSION.SDK_INT >= 28) isLooping = true
                    play()
                }
            }.getOrNull()
        }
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

    private fun stopAlert() {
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
        const val AUTO_SILENCE_MS = 10 * 60_000L

        fun ringIntent(context: Context, r: Ringing): Intent =
            Intent(context, RingService::class.java).setAction(ACTION_RING)
                .putExtra(EXTRA_KIND, r.kind.name).putExtra(EXTRA_ALARM_ID, r.alarmId).putExtra(EXTRA_LABEL, r.label)

        fun actionIntent(context: Context, action: String): Intent = Intent(context, RingService::class.java).setAction(action)
    }
}
