package dev.burixon.mockgps

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.android.RenderingEngine.Type

class MapRendererTest {
    @Test fun prefersVulkanWhenADeviceIsAvailable() {
        val engine = MapRenderer.select(true, { true }) { error("Unexpected fallback: $it") }
        assertEquals(Type.VULKAN, engine)
    }

    @Test fun skipsProbeWhenVulkanIsNotAdvertised() {
        assertFallback("MAP_OPENGL_NO_VULKAN", false) { error("Should not load Vulkan") }
    }

    @Test fun fallsBackWhenTheDriverEnumeratesNoDevices() {
        assertFallback("MAP_OPENGL_NO_DEVICE", true) { false }
    }

    @Test fun fallsBackWhenTheLoaderIsMissing() {
        assertFallback("MAP_OPENGL_PROBE_UNAVAILABLE", true) { throw UnsatisfiedLinkError() }
    }

    private fun assertFallback(reason: String, advertised: Boolean, probe: () -> Boolean) {
        val events = mutableListOf<String>()
        val engine = MapRenderer.select(advertised, probe) { events.add(it) }
        assertEquals(Type.OPENGL, engine)
        assertEquals(listOf(reason), events)
    }
}
