package dev.burixon.mockgps

import android.content.Context

/** Selected mock configuration only. Genuine location is ephemeral and never backed up. */
object State {
    private fun prefs(context: Context) = context.getSharedPreferences("mock_configuration", Context.MODE_PRIVATE)

    fun migrate(context: Context) {
        val p = prefs(context)
        val legacy = context.createDeviceProtectedStorageContext().getSharedPreferences("mockgps", Context.MODE_PRIVATE)
        if (p.getBoolean("migrated", false)) {
            // Retry privacy cleanup even if an earlier commit succeeded but legacy clearing failed.
            if (legacy.all.isNotEmpty()) legacy.commitChanges { clear() }
            return
        }
        val lat = legacy.getString("lat", null)?.toDoubleOrNull()
        val lon = legacy.getString("lon", null)?.toDoubleOrNull()
        p.commitChanges {
            putBoolean("migrated", true)
            putBoolean("legacy_unverified", legacy.all.isNotEmpty())
            // Old zero/zero may have been a silent fallback. Require explicit reselection after upgrade.
            if (lat != null && lon != null && validLat(lat) && validLon(lon) && !(lat == 0.0 && lon == 0.0)) {
                putString("lat", lat.toString())
                putString("lon", lon.toString())
            }
        }
        legacy.commitChanges { clear() } // clear genuine coordinates, open-control and boot flags
    }
    fun legacyProviderStateUnverified(context: Context): Boolean = prefs(context).getBoolean("legacy_unverified", false)
    fun clearLegacyUncertainty(context: Context) {
        prefs(context).commitChanges { putBoolean("legacy_unverified", false) }
    }
    fun setLocation(context: Context, lat: Double, lon: Double) {
        require(validLat(lat) && validLon(lon))
        prefs(context).commitChanges {
            putString("lat", lat.toString())
            putString("lon", lon.toString())
        }
        ControlCenter.changed(context)
    }
    fun getLat(context: Context): Double? = prefs(context).getString("lat", null)?.toDoubleOrNull()?.takeIf(::validLat)
    fun getLon(context: Context): Double? = prefs(context).getString("lon", null)?.toDoubleOrNull()?.takeIf(::validLon)
    fun isServiceRunning(context: Context): Boolean = ControlCenter.snapshot(context).service == dev.burixon.mockgps.core.ServiceState.INJECTING
    fun isBroadcastEnabled(context: Context): Boolean = AutomationAccess.isEnabled(context)
    fun setDrifting(context: Context, enabled: Boolean) {
        prefs(context).commitChanges { putBoolean("drifting", enabled) }
        ControlCenter.changed(context)
    }
    fun isDrifting(context: Context): Boolean = prefs(context).getBoolean("drifting", false)
    fun validLat(value: Double): Boolean = value.isFinite() && value in -90.0..90.0
    fun validLon(value: Double): Boolean = value.isFinite() && value in -180.0..180.0
}
