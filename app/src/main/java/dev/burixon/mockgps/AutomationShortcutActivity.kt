package dev.burixon.mockgps

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** System shortcut launch only; this non-exported activity never starts simulation. */
class AutomationShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accepted = AutomationShortcuts.dispatch(this, intent)
        // A NoDisplay activity must finish in onCreate. The private receiver keeps the
        // process eligible to finish replacing a consumed shortcut after this task exits.
        sendBroadcast(Intent(this, ShortcutRefreshReceiver::class.java))
        // Unattended commands must not launch the visible UI to recreate a missing session.
        // Only the explicit status action opens the app in this mode.
        val openStatus = accepted && runCatching {
            @Suppress("DEPRECATION")
            intent.extras?.get("command") == "status"
        }.getOrDefault(false)
        if (!AutomationSettings.unattendedEnabled(this) || openStatus) {
            // Visible review/status belongs in the normal app task, never this transient task.
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (!accepted) android.widget.Toast.makeText(this,
            "Shortcut expired or disabled. Reopen MockGPS and retry.", android.widget.Toast.LENGTH_LONG).show()
        finish()
    }
}

/** Completes launcher publication even when the shortcut was the app's last activity. */
class ShortcutRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        AutomationShortcuts.publish(context) { pending.finish() }
    }
}
