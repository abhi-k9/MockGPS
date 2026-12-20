package dev.burixon.mockgps

import android.content.Context
import dev.burixon.mockgps.core.CommandAuth
import dev.burixon.mockgps.engine.Coordinates
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class LocationPreset(val id: String, val name: String, val point: Coordinates, val automationAllowed: Boolean)

/** Private user-selected locations. Automation access is opt-in for each individual preset. */
internal object LocationPresets {
    const val CAPACITY = 50

    // After a failed commit the cached approval flags may differ from disk. Stop serving presets for this process.
    private var storageFailed = false
    private fun prefs(context: Context) = context.getSharedPreferences("location_presets", Context.MODE_PRIVATE)
    fun all(context: Context): List<LocationPreset> = readStoredJson {
        check(!storageFailed)
        val values = JSONArray(prefs(context).getString("values", "[]"))
        require(values.length() <= CAPACITY)
        val ids = mutableSetOf<String>()
        (0 until values.length()).map { index ->
            val value = values.getJSONObject(index)
            LocationPreset(value.getString("id"), value.getString("name"),
                Coordinates(value.getDouble("lat"), value.getDouble("lon")), value.opt("automation") as? Boolean ?: false)
                .also { require(it.point.valid && it.name.isNotBlank() && it.name.length <= 80 &&
                    CommandAuth.validId(it.id) && ids.add(it.id)) }
        }
    }
    /** A full list is recoverable by deleting a preset. Other storage failures propagate to the caller. */
    fun save(context: Context, name: String, point: Coordinates, approved: Boolean): LocationPreset? {
        require(name.isNotBlank() && name.length <= 80 && point.valid)
        val existing = all(context)
        if (existing.size >= CAPACITY) return null
        val preset = LocationPreset(UUID.randomUUID().toString(), name.trim(), point, approved)
        write(context, existing + preset)
        return preset
    }
    fun remove(context: Context, id: String) = write(context, all(context).filterNot { it.id == id })
    fun approve(context: Context, id: String, allowed: Boolean) = write(context,
        all(context).map { if (it.id == id) it.copy(automationAllowed = allowed) else it })
    private fun write(context: Context, values: List<LocationPreset>) {
        val array = JSONArray()
        values.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)
            .put("lat", it.point.latitude).put("lon", it.point.longitude).put("automation", it.automationAllowed)) }
        try { prefs(context).commitChanges { putString("values", array.toString()) } }
        catch (failure: RuntimeException) { storageFailed = true; throw failure }
    }
}
