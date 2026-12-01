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
)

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
            .commit()
        _state.value = next
        return next
    }

    private fun read() = ClockState(
        stopwatch = prefs.getString("stopwatch", null)?.let { parseStopwatch(it) } ?: StopwatchState(),
        timer = prefs.getString("timer", null)?.let { parseTimer(it) } ?: TimerState(),
        alarms = prefs.getString("alarms", null)?.let { parseAlarms(it) } ?: emptyList(),
    )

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
        t.endsAt?.let { put("endsAt", it) }
        t.pausedRemainingMs?.let { put("pausedRemainingMs", it) }
    }.toString()

    private fun parseTimer(json: String) = runCatching {
        val o = JSONObject(json)
        TimerState(
            durationMs = o.optLong("durationMs", TimerState.DEFAULT_DURATION_MS),
            endsAt = if (o.has("endsAt")) o.getLong("endsAt") else null,
            pausedRemainingMs = if (o.has("pausedRemainingMs")) o.getLong("pausedRemainingMs") else null,
            label = o.optString("label"),
        )
    }.getOrNull()

    private fun alarmJson(a: Alarm) = JSONObject().apply {
        put("id", a.id); put("hour", a.hour); put("minute", a.minute); put("days", JSONArray(a.days.sorted()))
        put("label", a.label); put("enabled", a.enabled)
        a.snoozedUntil?.let { put("snoozedUntil", it) }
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
                snoozedUntil = if (o.has("snoozedUntil")) o.getLong("snoozedUntil") else null,
            )
        }
    }.getOrDefault(emptyList())
}
