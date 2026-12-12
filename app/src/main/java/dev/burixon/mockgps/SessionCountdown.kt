package dev.burixon.mockgps

import android.content.Context
import android.text.format.DateUtils
import dev.burixon.mockgps.core.OverrideKind
import dev.burixon.mockgps.core.PolicySnapshot

/** Show which deadline will take effect. The timer editor also needs the value its ±5 buttons adjust. */
internal fun Context.sessionCountdown(state: PolicySnapshot, now: Long): String? {
    fun remaining(deadline: Long) = DateUtils.formatElapsedTime(((deadline - now).coerceAtLeast(0) + 999) / 1000)
    val deadline = state.nextSessionDeadline ?: return null
    val label = when {
        state.sessionLimitFirst -> R.string.session_countdown
        state.temporary?.kind == OverrideKind.SIMULATE -> R.string.timed_simulation_status
        else -> R.string.timed_stop_status
    }
    val countdown = getString(label, remaining(deadline))
    val timer = state.temporary
    if (!state.sessionLimitFirst || timer == null) return countdown
    val timerLabel = if (timer.kind == OverrideKind.SIMULATE) R.string.simulation_timer else R.string.stop_timer
    return countdown + "\n" + getString(timerLabel, remaining(timer.endsAtElapsed))
}
