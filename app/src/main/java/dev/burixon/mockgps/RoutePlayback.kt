package dev.burixon.mockgps

import android.content.Context
import dev.burixon.mockgps.core.GpxRoute
import dev.burixon.mockgps.core.RoutePlan
import dev.burixon.mockgps.core.RoutePoint
import dev.burixon.mockgps.engine.Coordinates
import org.json.JSONArray
import java.io.InputStream

/** Bounded local route data; file names, GPX metadata and content URIs are not retained. */
internal object RoutePlayback {
    private fun prefs(context: Context) = context.getSharedPreferences("route_playback", Context.MODE_PRIVATE)
    // An unreadable switch must go through load() and fail before injection. Silently
    // selecting the last fixed point would simulate a different location.
    fun enabled(context: Context) = readPreference(true) { prefs(context).getBoolean("enabled", false) }

    fun load(context: Context): RoutePlan? = readStoredJson {
        val stored = prefs(context)
        val active = stored.getBoolean("enabled", false)
        val values = JSONArray(stored.getString("points", "[]"))
        if (!active && values.length() == 0) return@readStoredJson null
        // Treat a damaged preference as a storage failure, just like a malformed JSON record.
        check(values.length() in 2..RoutePlan.MAX_POINTS) { "Invalid stored route length" }
        val points = (0 until values.length()).map {
            val point = values.getJSONArray(it)
            check(point.length() == 3) { "Invalid stored waypoint" }
            fun number(index: Int) = (point.get(index) as? Number)?.toDouble()
                ?: error("Invalid stored coordinate")
            RoutePoint(Coordinates(number(0), number(1)), number(2))
        }
        RoutePlan(points, stored.getFloat("speed", 1.4f).toDouble())
    }
    /** Build the preference payload on the import worker. Only the final write runs on the main thread. */
    class Import(stream: InputStream) {
        private val encoded = JSONArray().apply {
            for (point in GpxRoute.read(stream)) {
                put(JSONArray().put(point.point.latitude).put(point.point.longitude).put(point.altitude))
            }
        }.toString()

        fun save(context: Context) = prefs(context).commitChanges {
            // A replacement must also recover a route with a corrupt stored speed.
            remove("speed")
            putString("points", encoded)
            putBoolean("enabled", false)
        }
    }

    fun disable(context: Context) {
        if (enabled(context)) prefs(context).commitChanges { putBoolean("enabled", false) }
    }

    fun enable(context: Context, speed: Double) {
        require(speed.isFinite() && speed in 0.1..100.0)
        prefs(context).commitChanges {
            putBoolean("enabled", true)
            putFloat("speed", speed.toFloat())
        }
    }
    fun clear(context: Context) = prefs(context).commitChanges { clear() }
}
