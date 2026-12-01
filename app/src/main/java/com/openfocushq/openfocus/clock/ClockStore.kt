package com.openfocushq.openfocus.clock

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class ClockState(
    val stopwatch: StopwatchState = StopwatchState(),
    val timer: TimerState = TimerState(),
    val alarms: List<Alarm> = emptyList(),
    val presets: List<TimerPreset> = DEFAULT_PRESETS,
    val settings: ClockSettings = ClockSettings(),
    val bedtime: Bedtime = Bedtime(),
    /** True while Do Not Disturb is on because of bedtime, so we only undo our own change. */
    val dndByBedtime: Boolean = false,
    /** Streak per tracked alarm type. */
    val streaks: Map<AlarmType, StreakState> = emptyMap(),
    /** Start time of the night last checked in for at bedtime (one a night). */
    val lastCheckInNight: Long = 0,
) {
    companion object {
        /** Common timers offered until the user changes the list. */
        val DEFAULT_PRESETS = listOf(
            TimerPreset("preset_plank", "Plank", 60_000),
            TimerPreset("preset_teeth", "Brush teeth", 2 * 60_000),
            TimerPreset("preset_tea", "Tea", 3 * 60_000),
            TimerPreset("preset_nap", "Power nap", 20 * 60_000),
        )
    }
}

/** SharedPreferences-backed store for [ClockState], kept apart from the app settings. */
class ClockStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("openfocus_clock", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ClockState> = _state.asStateFlow()
    val value: ClockState get() = _state.value

    @Synchronized
    fun update(transform: (ClockState) -> ClockState): ClockState {
        val next = transform(_state.value)
        // commit() rather than apply(): alarm receivers may be killed right after they return.
        prefs.edit()
            .putString("stopwatch", stopwatchJson(next.stopwatch))
            .putString("timer", timerJson(next.timer))
            .putString("alarms", JSONArray(next.alarms.map { alarmJson(it) }).toString())
            .putString("presets", JSONArray(next.presets.map { presetJson(it) }).toString())
            .putString("settings", settingsJson(next.settings))
            .putString("bedtime", bedtimeJson(next.bedtime))
            .putBoolean("dndByBedtime", next.dndByBedtime)
            .putString("streaks", JSONObject().apply {
                next.streaks.forEach { (t, st) ->
                    put(t.name, JSONObject().apply {
                        put("current", st.current); put("best", st.best)
                        put("lastSuccessDay", st.lastSuccessDay); put("lastMissDay", st.lastMissDay)
                    })
                }
            }.toString())
            .putLong("lastCheckInNight", next.lastCheckInNight)
            .commit()
        _state.value = next
        return next
    }

    private fun read() = ClockState(
        stopwatch = prefs.getString("stopwatch", null)?.let { parseStopwatch(it) } ?: StopwatchState(),
        timer = prefs.getString("timer", null)?.let { parseTimer(it) } ?: TimerState(),
        alarms = prefs.getString("alarms", null)?.let { parseAlarms(it) } ?: emptyList(),
        presets = prefs.getString("presets", null)?.let { parsePresets(it) } ?: ClockState.DEFAULT_PRESETS,
        settings = prefs.getString("settings", null)?.let { parseSettings(it) } ?: ClockSettings(),
        bedtime = prefs.getString("bedtime", null)?.let { parseBedtime(it) } ?: Bedtime(),
        dndByBedtime = prefs.getBoolean("dndByBedtime", false),
        streaks = prefs.getString("streaks", null)?.let { parseStreaks(it) } ?: emptyMap(),
        lastCheckInNight = prefs.getLong("lastCheckInNight", 0),
    )

    private fun parseStreaks(json: String): Map<AlarmType, StreakState> = runCatching {
        val o = JSONObject(json)
        o.keys().asSequence().mapNotNull { k ->
            val t = runCatching { AlarmType.valueOf(k) }.getOrNull() ?: return@mapNotNull null
            val v = o.getJSONObject(k)
            t to StreakState(
                current = v.optInt("current"), best = v.optInt("best"),
                lastSuccessDay = v.optLong("lastSuccessDay", Long.MIN_VALUE), lastMissDay = v.optLong("lastMissDay", Long.MIN_VALUE),
            )
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun bedtimeJson(b: Bedtime) = JSONObject().apply {
        put("enabled", b.enabled); put("bedHour", b.bedHour); put("bedMinute", b.bedMinute)
        put("wakeHour", b.wakeHour); put("wakeMinute", b.wakeMinute); put("days", JSONArray(b.days.sorted()))
        put("reminderMinutes", b.reminderMinutes); put("wakeAlarm", b.wakeAlarm); put("dnd", b.dnd); put("blockApps", b.blockApps)
    }.toString()

    private fun parseBedtime(json: String): Bedtime? = runCatching {
        val o = JSONObject(json)
        val days = o.optJSONArray("days")
        val d = Bedtime()
        Bedtime(
            enabled = o.optBoolean("enabled", false),
            bedHour = o.optInt("bedHour", d.bedHour), bedMinute = o.optInt("bedMinute", d.bedMinute),
            wakeHour = o.optInt("wakeHour", d.wakeHour), wakeMinute = o.optInt("wakeMinute", d.wakeMinute),
            days = if (days == null) d.days else List(days.length()) { days.getInt(it) }.filter { it in 1..7 }.toSet(),
            reminderMinutes = o.optInt("reminderMinutes", d.reminderMinutes),
            wakeAlarm = o.optBoolean("wakeAlarm", true), dnd = o.optBoolean("dnd", false), blockApps = o.optBoolean("blockApps", false),
        )
    }.getOrNull()

    private fun JSONObject.optLongOrNull(key: String): Long? = if (has(key) && !isNull(key)) getLong(key) else null
    private fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null

    private fun stopwatchJson(s: StopwatchState) = JSONObject().apply {
        put("running", s.running); put("startedAt", s.startedAt); put("accumulatedMs", s.accumulatedMs)
        put("laps", JSONArray(s.laps))
    }.toString()

    private fun parseStopwatch(json: String) = runCatching {
        val o = JSONObject(json)
        val laps = o.optJSONArray("laps")
        StopwatchState(
            running = o.optBoolean("running"), startedAt = o.optLong("startedAt"), accumulatedMs = o.optLong("accumulatedMs"),
            laps = if (laps == null) emptyList() else List(laps.length()) { laps.getLong(it) },
        )
    }.getOrNull()

    private fun timerJson(t: TimerState) = JSONObject().apply {
        put("durationMs", t.durationMs); put("label", t.label)
        t.habitId?.let { put("habitId", it) }
        t.endsAt?.let { put("endsAt", it) }
        t.pausedRemainingMs?.let { put("pausedRemainingMs", it) }
    }.toString()

    private fun parseTimer(json: String) = runCatching {
        val o = JSONObject(json)
        TimerState(
            durationMs = o.optLong("durationMs", TimerState.DEFAULT_DURATION_MS),
            endsAt = o.optLongOrNull("endsAt"),
            pausedRemainingMs = o.optLongOrNull("pausedRemainingMs"),
            label = o.optString("label"),
            habitId = o.optStringOrNull("habitId"),
        )
    }.getOrNull()

    private fun alarmJson(a: Alarm) = JSONObject().apply {
        put("id", a.id); put("hour", a.hour); put("minute", a.minute); put("days", JSONArray(a.days.sorted()))
        put("label", a.label); put("enabled", a.enabled)
        a.snoozedUntil?.let { put("snoozedUntil", it) }
        a.ringtone?.let { put("ringtone", it) }
        put("ringtoneName", a.ringtoneName); put("vibrate", a.vibrate)
        put("snoozeMinutes", a.snoozeMinutes); put("snoozeTimes", a.snoozeTimes); put("snoozeCount", a.snoozeCount)
        put("deleteAfterRing", a.deleteAfterRing)
        a.skipAt?.let { put("skipAt", it) }
        put("type", a.type.name); put("armedAt", a.armedAt)
    }

    private fun parseAlarms(json: String): List<Alarm> = runCatching {
        val arr = JSONArray(json)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val days = o.optJSONArray("days")
            Alarm(
                id = o.getString("id"), hour = o.getInt("hour"), minute = o.getInt("minute"),
                days = if (days == null) emptySet() else List(days.length()) { days.getInt(it) }.filter { it in 1..7 }.toSet(),
                label = o.optString("label"), enabled = o.optBoolean("enabled", true),
                snoozedUntil = o.optLongOrNull("snoozedUntil"),
                ringtone = o.optStringOrNull("ringtone"), ringtoneName = o.optString("ringtoneName"),
                vibrate = o.optBoolean("vibrate", true),
                snoozeMinutes = o.optInt("snoozeMinutes", Alarm.DEFAULT_SNOOZE_MINUTES),
                snoozeTimes = o.optInt("snoozeTimes", Alarm.DEFAULT_SNOOZE_TIMES),
                snoozeCount = o.optInt("snoozeCount", 0),
                deleteAfterRing = o.optBoolean("deleteAfterRing", false),
                skipAt = o.optLongOrNull("skipAt"),
                type = runCatching { AlarmType.valueOf(o.optString("type")) }.getOrDefault(AlarmType.REGULAR),
                armedAt = o.optLong("armedAt", 0),
            )
        }
    }.getOrDefault(emptyList())

    private fun presetJson(p: TimerPreset) = JSONObject().apply {
        put("id", p.id); put("name", p.name); put("durationMs", p.durationMs)
        p.habitId?.let { put("habitId", it) }
    }

    private fun parsePresets(json: String): List<TimerPreset>? = runCatching {
        val arr = JSONArray(json)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TimerPreset(o.getString("id"), o.optString("name"), o.getLong("durationMs"), o.optStringOrNull("habitId"))
        }
    }.getOrNull()

    private fun settingsJson(s: ClockSettings) = JSONObject().apply {
        put("ringMinutes", s.ringMinutes); put("volumeButtons", s.volumeButtons.name)
        put("gradualVolume", s.gradualVolume); put("upcomingNotice", s.upcomingNotice)
        s.defaultRingtone?.let { put("defaultRingtone", it) }
        put("defaultRingtoneName", s.defaultRingtoneName)
        s.timerRingtone?.let { put("timerRingtone", it) }
        put("timerRingtoneName", s.timerRingtoneName); put("timerVibrate", s.timerVibrate); put("snoozeCost", s.snoozeCost)
    }.toString()

    private fun parseSettings(json: String): ClockSettings? = runCatching {
        val o = JSONObject(json)
        ClockSettings(
            ringMinutes = o.optInt("ringMinutes", 5),
            volumeButtons = runCatching { VolumeButtonAction.valueOf(o.optString("volumeButtons")) }.getOrDefault(VolumeButtonAction.VOLUME),
            gradualVolume = o.optBoolean("gradualVolume", false),
            upcomingNotice = o.optBoolean("upcomingNotice", true),
            defaultRingtone = o.optStringOrNull("defaultRingtone"), defaultRingtoneName = o.optString("defaultRingtoneName"),
            timerRingtone = o.optStringOrNull("timerRingtone"), timerRingtoneName = o.optString("timerRingtoneName"),
            timerVibrate = o.optBoolean("timerVibrate", true),
            snoozeCost = o.optInt("snoozeCost", 5),
        )
    }.getOrNull()
}
