package dev.burixon.mockgps

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.burixon.mockgps.core.PolicySnapshot

/** The persisted policy is authoritative; every callback rechecks its current elapsed deadline. */
internal object SessionDeadline {
    private val handler = Handler(Looper.getMainLooper())
    fun precise(context: Context): Boolean = try {
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    } catch (_: RuntimeException) { false }
    private var scheduled: Long? = null
    private var exactAllowed: Boolean? = null
    fun schedule(context: Context, state: PolicySnapshot) {
        // A single alarm serves both limits. After delivery the controller reconciles whichever is due.
        val target = state.nextSessionDeadline
        val exact = target != null && precise(context)
        if (target == scheduled && exactAllowed == exact) return
        // Keep the awake-process fallback even if Android rejects the alarm. Cache only successful
        // registrations so a later policy update or resume can retry a failed alarm.
        handler.removeCallbacksAndMessages(null)
        if (target != null) {
            val app = context.applicationContext
            handler.postDelayed({ delivered(app) }, (target - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
        try {
            updateAlarm(context, target, exact)
            scheduled = target
            exactAllowed = exact
        } catch (_: RuntimeException) {
            exactAllowed = null
            EventHistory.record("TIMER_ALARM_UNAVAILABLE")
        }
    }
    fun delivered(context: Context) {
        scheduled = null
        ControlCenter.expireSessions(context)
        schedule(context, ControlCenter.snapshot(context))
    }
    private fun updateAlarm(context: Context, target: Long?, exact: Boolean) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val callback = PendingIntent.getBroadcast(context, 2010, Intent(context, SessionDeadlineReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarm.cancel(callback)
        if (target == null) return
        if (exact) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, target, callback)
                return
            } catch (_: SecurityException) {
                // Exact alarm access can be revoked between the permission check and registration.
            }
        }
        alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, target, callback)
    }
}

class SessionDeadlineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        EventHistory.record("TIMER_ALARM_DELIVERED")
        SessionDeadline.delivered(context)
    }
}

class OverrideActionReceiver : BroadcastReceiver() {
    companion object {
        const val STEP_MILLIS = 5 * 60_000L
        private const val EXTEND = "extend"
        private const val REDUCE = "reduce"

        /** The data URI is part of PendingIntent identity. Old views cannot adjust a new timer. */
        fun adjustment(context: Context, id: Long, extend: Boolean): PendingIntent {
            val action = if (extend) EXTEND else REDUCE
            val intent = Intent(context, OverrideActionReceiver::class.java).setAction(action)
                .setData("mockgps://override/$id/$action".toUri()).putExtra("session", id)
            return PendingIntent.getBroadcast(context, 2021, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("session", -1)
        when (intent.action) {
            EXTEND -> ControlCenter.adjustOverride(context, id, STEP_MILLIS)
            REDUCE -> ControlCenter.adjustOverride(context, id, -STEP_MILLIS)
        }
    }
}
