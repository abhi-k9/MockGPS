package dev.burixon.mockgps

import android.content.Context

/** Extra change alerts are independent of Android's required foreground-service notification. */
enum class AlertMode { NOTIFICATION, TOAST, BOTH, NONE }

/** Explicit local consent and presentation preferences; application backup is disabled. */
object AutomationSettings {
    private var unattendedWriteFailed = false
    private var presetAccessWriteFailed = false
    private var maxSessionFallback: Int? = null
    private fun preferences(context: Context) =
        context.getSharedPreferences("automation_settings", Context.MODE_PRIVATE)

    fun unattendedEnabled(context: Context): Boolean =
        !unattendedWriteFailed &&
            readPreference(false) { preferences(context).getBoolean("unattended_enabled", false) }

    // Store the wall-clock boundary in the same transaction as consent. Each sender keeps
    // its own replay counter, so changing one credential cannot bypass this boundary.
    fun approvalChangedAt(context: Context): Long =
        readPreference(Long.MAX_VALUE) { preferences(context).getLong("approval_changed_at", -1) }

    internal fun setUnattendedEnabled(context: Context, enabled: Boolean) {
        // A failed commit can still change SharedPreferences' in-memory value.
        // Do not expose an unpersisted grant to later foreground-service calls.
        try {
            preferences(context).commitChanges("Automation settings unavailable") {
                putBoolean("unattended_enabled", enabled)
                putLong("approval_changed_at", System.currentTimeMillis())
            }
            unattendedWriteFailed = false
        } catch (failure: RuntimeException) {
            unattendedWriteFailed = true
            throw failure
        }
    }

    fun alertMode(context: Context): AlertMode =
        runCatching {
            AlertMode.valueOf(preferences(context).getString("alert_mode", AlertMode.TOAST.name)!!)
        }.getOrDefault(AlertMode.TOAST)

    fun errorAlerts(context: Context): Boolean = readPreference(true) { preferences(context).getBoolean("error_alerts", true) }
    internal fun setErrorAlerts(context: Context, enabled: Boolean) {
        preferences(context).commitChanges { putBoolean("error_alerts", enabled) }
        if (!enabled) context.getSystemService(android.app.NotificationManager::class.java).cancel(2004)
    }
    // Use the shortest supported limit for damaged values. Zero would remove the limit.
    fun maxSessionMinutes(context: Context): Int = maxSessionFallback ?:
        readPreference(1) { preferences(context).getInt("max_session_minutes", 0).takeIf { it in 0..1440 } ?: 1 }
    internal fun setMaxSessionMinutes(context: Context, minutes: Int) {
        require(minutes in 0..1440)
        // Keep enforcing the previous limit if the edited value reaches memory but fails to reach disk.
        val previous = maxSessionMinutes(context)
        try {
            preferences(context).commitChanges { putInt("max_session_minutes", minutes) }
            maxSessionFallback = null
        } catch (failure: RuntimeException) { maxSessionFallback = previous; throw failure }
    }
    fun defaultPresetAccess(context: Context): Boolean = !presetAccessWriteFailed &&
        readPreference(false) { preferences(context).getBoolean("default_preset_access", false) }
    internal fun setDefaultPresetAccess(context: Context, enabled: Boolean) {
        try {
            preferences(context).commitChanges { putBoolean("default_preset_access", enabled) }
            presetAccessWriteFailed = false
        } catch (failure: RuntimeException) { presetAccessWriteFailed = true; throw failure }
    }

    internal fun setAlertMode(context: Context, mode: AlertMode) {
        if (mode == AlertMode.TOAST || mode == AlertMode.NONE)
            context.getSystemService(android.app.NotificationManager::class.java).cancel(2003)
        preferences(context).commitChanges("Alert settings unavailable") { putString("alert_mode", mode.name) }
    }
}
