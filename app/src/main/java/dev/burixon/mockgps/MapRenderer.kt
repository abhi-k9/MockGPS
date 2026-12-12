package dev.burixon.mockgps

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.annotation.Keep
import androidx.annotation.MainThread
import org.maplibre.android.MapLibre
import org.maplibre.android.RenderingEngine.Type
import org.maplibre.android.WellKnownTileServer

/** MapLibre loads one native engine per process. A render-thread failure is too late to switch. */
internal object MapRenderer {
    // Vulkan 1.0.3 is the minimum in MapLibre's dual-engine manifest.
    private const val MIN_VULKAN = 0x400003

    @MainThread
    fun initialize(context: Context) {
        if (MapLibre.hasInstance()) return
        val advertised = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, MIN_VULKAN,
        )
        val engine = select(advertised, ::probeVulkan) { reason ->
            Log.w("MockGPS", "Falling back to OpenGL for the map ($reason)")
            EventHistory.record(reason)
        }
        MapLibre.getInstance(context, null, WellKnownTileServer.MapLibre, engine)
    }

    internal fun select(advertised: Boolean, probe: () -> Boolean, fallback: (String) -> Unit): Type {
        val reason = if (!advertised) {
            "MAP_OPENGL_NO_VULKAN"
        } else try {
            if (probe()) return Type.VULKAN
            "MAP_OPENGL_NO_DEVICE"
        } catch (_: UnsatisfiedLinkError) {
            "MAP_OPENGL_PROBE_UNAVAILABLE"
        }
        fallback(reason)
        return Type.OPENGL
    }

    private fun probeVulkan(): Boolean {
        System.loadLibrary("mockgps_renderer")
        return hasVulkanDevice()
    }

    @Keep
    private external fun hasVulkanDevice(): Boolean
}
