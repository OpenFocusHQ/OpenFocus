package com.openfocushq.openfocus.ui.clock

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import com.openfocushq.openfocus.R
import com.openfocushq.openfocus.clock.AlarmType
import com.openfocushq.openfocus.clock.ClockRewards

/** Icon, name and "I did it" wording for each alarm type. */
object AlarmTypeUi {
    fun icon(type: AlarmType): ImageVector = when (type) {
        AlarmType.REGULAR -> Icons.Filled.Alarm
        AlarmType.WAKE_UP -> Icons.Filled.WbSunny
        AlarmType.SLEEP -> Icons.Filled.Bedtime
        AlarmType.WORKOUT -> Icons.Filled.FitnessCenter
        AlarmType.MEDICINE -> Icons.Filled.Medication
    }

    @StringRes fun name(type: AlarmType): Int = ClockRewards.typeName(type)

    /** The button that stops the ring, e.g. "I'm up" for a wake-up alarm. */
    @StringRes fun doneLabel(type: AlarmType): Int = when (type) {
        AlarmType.REGULAR -> R.string.clock_dismiss
        AlarmType.WAKE_UP -> R.string.clock_done_wake_up
        AlarmType.SLEEP -> R.string.clock_done_sleep
        AlarmType.WORKOUT -> R.string.clock_done_workout
        AlarmType.MEDICINE -> R.string.clock_done_medicine
    }

    /** One line on what keeps the streak going. */
    @StringRes fun rule(type: AlarmType): Int = when (type) {
        AlarmType.REGULAR -> R.string.clock_rule_regular
        AlarmType.WAKE_UP -> R.string.clock_rule_wake_up
        AlarmType.SLEEP -> R.string.clock_rule_sleep
        AlarmType.WORKOUT, AlarmType.MEDICINE -> R.string.clock_rule_done
    }
}
