package dev.burixon.mockgps

import android.content.Context
import java.security.SecureRandom

/** Private credential-protected preferences; excluded from cloud backup and device transfer. */
object AutomationAccess {
    // A failed preferences commit can still change the in-memory token. Block access until a write succeeds.
    private var storageFailed = false
    private fun prefs(context: Context) = context.getSharedPreferences("automation_access", Context.MODE_PRIVATE)
    fun isEnabled(context: Context): Boolean = !storageFailed && prefs(context).getBoolean("enabled", false)
    fun token(context: Context): String? = if (isEnabled(context)) prefs(context).getString("token", null) else null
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
        val token = p.getString("token", null) ?: ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        p.commitChanges {
            putString("token", token)
            putBoolean("enabled", true)
        }
    }
    fun revoke(context: Context): Boolean = ControlCenter.setIntegrationEnabled(context, false)
}
