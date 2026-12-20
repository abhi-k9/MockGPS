package dev.burixon.mockgps

import android.content.Context
import dev.burixon.mockgps.core.*

/** Credential-protected, backup-excluded policy snapshot; one atomic preference transaction. */
internal class PolicyStore(context: Context) {
    private val prefs = context.getSharedPreferences("control_policy", Context.MODE_PRIVATE)
    /** Restore mode, delay, and replay counters. A new process needs fresh evidence of readiness and injection. */
    fun load(): PolicySnapshot {
        val mode = runCatching { OperatingMode.valueOf(prefs.getString("mode", "FORCE_REAL")!!) }
            .getOrDefault(OperatingMode.FORCE_REAL)
        val interrupted = readPreference(true) { prefs.getBoolean("temporary_active", false) }
        // Never reset replay protection because an unrelated preference became unreadable.
        // An invalid counter blocks existing grants until the user rotates the credential.
        val sequence = readPreference(Long.MAX_VALUE) { prefs.getLong("last_sequence", -1) }
        val event = readPreference(Long.MAX_VALUE) { prefs.getLong("last_event", -1) }
        return PolicySnapshot(mode = if (interrupted) OperatingMode.FORCE_REAL else mode,
            result = if (interrupted) "TIMER_INTERRUPTED" else "RECOVERY_REQUIRED",
            generation = readPreference(0L) { prefs.getLong("generation", 0) },
            lastEventTime = event.takeIf { it >= -1 } ?: Long.MAX_VALUE,
            lastSequence = sequence.takeIf { it >= -1 } ?: Long.MAX_VALUE,
            delaySeconds = readPreference(120L) { prefs.getLong("delay", 120) }.coerceIn(0, 86400))
    }
    fun save(s: PolicySnapshot) {
        prefs.commitChanges("Policy storage unavailable") {
            // This file is exclusively for recovery. Drop old snapshots of live
            // providers, pending deadlines and other observations that cannot be restored.
            if (prefs.contains("schema")) clear()
            putString("mode", s.mode.name)
            putBoolean("temporary_active", s.temporary != null)
            putLong("generation", s.generation)
            putLong("last_sequence", s.lastSequence)
            putLong("last_event", s.lastEventTime)
            putLong("delay", s.delaySeconds)
        }
    }
}
