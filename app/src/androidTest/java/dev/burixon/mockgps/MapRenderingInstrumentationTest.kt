package dev.burixon.mockgps

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.util.Log
import android.widget.FrameLayout
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.RenderingEngine
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Exercise the native renderer inside the real activity without relying on a tile server. */
@RunWith(AndroidJUnit4::class)
class MapRenderingInstrumentationTest {
    @Test fun mapDrawsAndProjectsAcrossTheDateLine() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val styleReady = CountDownLatch(1)
            val frameReady = CountDownLatch(1)
            val image = AtomicReference<Bitmap?>()
            lateinit var view: MapView
            lateinit var map: MapLibreMap
            scenario.onActivity { activity ->
                val fallback = EventHistory.report().lines().filter { "MAP_OPENGL_" in it }
                val engine = RenderingEngine.getCurrentType()
                Log.i("MapRenderingTest", "MapLibre engine $engine")
                InstrumentationRegistry.getArguments().getString("expectedRenderer")?.let { expected ->
                    assertEquals("Unexpected map renderer", expected, engine.name)
                }
                val usingOpenGL = engine == RenderingEngine.Type.OPENGL
                assertEquals(if (usingOpenGL) 1 else 0, fallback.size)
                assertTrue("Native probe missing", fallback.none { "PROBE_UNAVAILABLE" in it })
                view = activity.findViewById<FrameLayout>(R.id.mapContainer)
                    .children.filterIsInstance<MapView>().single()
                view.getMapAsync { loaded ->
                    map = loaded
                    val style = """{"version":8,"sources":{},"layers":[
                        {"id":"background","type":"background","paint":{"background-color":"#214d7b"}}
                    ]}"""
                    map.setStyle(Style.Builder().fromJson(style)) { styleReady.countDown() }
                }
            }
            assertTrue("Local map style did not load", styleReady.await(60, TimeUnit.SECONDS))
            scenario.onActivity {
                // Moving east through 180° must still project the wrapped point to the screen center.
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(0.0, 179.99), 8.0))
                val center = PointF(view.width / 2f, view.height / 2f)
                val east = map.projection.fromScreenLocation(PointF(center.x + 48f, center.y))
                map.moveCamera(CameraUpdateFactory.newLatLng(east))
                val wrapped = map.projection.fromScreenLocation(center).wrap()
                assertTrue("Unexpected longitude ${wrapped.longitude}", wrapped.longitude in -180.0..-179.0)
                val projected = map.projection.toScreenLocation(wrapped)
                assertEquals(center.x, projected.x, 2f)
                assertEquals(center.y, projected.y, 2f)
                // A snapshot includes the MapView foreground, which covers the first few frames
                // even after the style callback. Wait for an unobscured frame before sampling.
                lateinit var listener: MapView.OnDidFinishRenderingFrameWithStatsListener
                listener = MapView.OnDidFinishRenderingFrameWithStatsListener { fully, _ ->
                    if (fully && view.foreground == null) {
                        view.removeOnDidFinishRenderingFrameListener(listener)
                        map.snapshot { bitmap ->
                            image.set(bitmap)
                            frameReady.countDown()
                        }
                    } else {
                        map.triggerRepaint()
                    }
                }
                view.addOnDidFinishRenderingFrameListener(listener)
                map.triggerRepaint()
            }
            assertTrue("No frame returned", frameReady.await(60, TimeUnit.SECONDS))
            val bitmap = requireNotNull(image.get())
            val color = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            // Allow small differences in color conversion between GPU drivers.
            assertTrue("Unexpected frame color ${Integer.toHexString(color)}",
                abs(Color.red(color) - 33) < 9 && abs(Color.green(color) - 77) < 9 && abs(Color.blue(color) - 123) < 9)
        }
    }
}
