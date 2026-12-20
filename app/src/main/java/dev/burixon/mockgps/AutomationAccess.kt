package dev.burixon.mockgps

import android.content.Context
import dev.burixon.mockgps.core.CommandAuth

/** Private credential-protected preferences; excluded from cloud backup and device transfer. */
object AutomationAccess {
    // A failed preferences commit can still change the in-memory token. Block access until a write succeeds.
    private var storageFailed = false
    private fun prefs(context: Context) = context.getSharedPreferences("automation_access", Context.MODE_PRIVATE)
    fun isEnabled(context: Context): Boolean =
        !storageFailed && readPreference(false) { prefs(context).getBoolean("enabled", false) }
    fun token(context: Context): String? = if (isEnabled(context)) {
        readPreference(null) { prefs(context).getString("token", null) }?.takeIf(CommandAuth::validTokenFormat)
    } else null
    internal fun setEnabled(context: Context, enabled: Boolean) {
        try { writeEnabled(context, enabled); storageFailed = false }
        catch (failure: RuntimeException) { storageFailed = true; throw failure }
    }
    private fun writeEnabled(context: Context, enabled: Boolean) {
        val p = prefs(context)
        if (!enabled) {
            p.commitChanges {
                putBoolean("enabled", false)
                remove("token")
            }
            return
        }
        // A previously disabled or failed grant must never resurrect an old credential.
        val token = token(context)
        p.commitChanges {
            putString("token", token ?: CommandAuth.newToken())
            putBoolean("enabled", true)
        }
    }
    fun revoke(context: Context): Boolean = ControlCenter.setIntegrationEnabled(context, false)
}
