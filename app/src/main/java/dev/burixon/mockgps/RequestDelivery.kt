package dev.burixon.mockgps

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.burixon.mockgps.core.PolicySnapshot

/** Android delivery of a delayed request. Only the controller can approve or start it. */
internal object RequestDelivery {
    private const val REQUEST_ID = 2001
    private const val NOTIFICATION_ID = 2002
    private const val CHANNEL = "automation_requests"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun alarm(context: Context, generation: Long) = PendingIntent.getBroadcast(
        context, REQUEST_ID, Intent(context, DelayReceiver::class.java).putExtra("generation", generation), FLAGS,
    )

    fun cancel(context: Context) {
        // A stale delivery also has to pass the generation and elapsed deadline checks.
        // A failed cancellation must never interrupt provider cleanup.
        try {
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context, -1))
        } catch (_: RuntimeException) { EventHistory.record("REQUEST_ALARM_CANCEL_FAILED") }
        try {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        } catch (_: RuntimeException) { EventHistory.record("REQUEST_NOTIFICATION_CANCEL_FAILED") }
    }

    fun schedule(context: Context, state: PolicySnapshot): Boolean {
        val deadline = state.pendingAtElapsed ?: return false
        return try {
            context.getSystemService(AlarmManager::class.java).set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, alarm(context, state.generation),
            )
            true
        } catch (_: RuntimeException) { false }
    }

    fun showConfirmation(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return try {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, "Automation requests", NotificationManager.IMPORTANCE_DEFAULT,
            ))
            if (!manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
            ) return false
            val open = PendingIntent.getActivity(context, REQUEST_ID, Intent(context, MainActivity::class.java), FLAGS)
            manager.notify(NOTIFICATION_ID, Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mock_location).setContentTitle("Simulation requested")
                .setContentText("Open MockGPS to review readiness state and confirm.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
            true
        } catch (_: RuntimeException) { false }
    }
}
