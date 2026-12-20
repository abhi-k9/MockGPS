package dev.burixon.mockgps

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class PlaybackControlsInstrumentationTest {
    @Test fun timerEditorRestoresTypedDurationAfterRecreation() {
        ActivityScenario.launch(OverrideActivity::class.java).use { scenario ->
            scenario.onActivity { it.findViewById<EditText>(R.id.overrideDuration).setText("37") }
            scenario.recreate()
            scenario.onActivity {
                assertEquals("37", it.findViewById<EditText>(R.id.overrideDuration).text.toString())
            }
        }
    }

    @Test fun durationEditorAcceptsLocalizedAndAsciiDigits() {
        ActivityScenario.launch(OverrideActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val config = Configuration(activity.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag("ar-EG-u-nu-arab"))
                }
                val localized = activity.createConfigurationContext(config)
                val input = EditText(ContextThemeWrapper(localized, android.R.style.Theme_Material_Light))
                input.setIntegerValue(1440)
                assertEquals("١٤٤٠", input.text.toString())
                assertEquals(1440, input.text.toString().toIntOrNull())
                input.setText("15")
                assertEquals("15", input.text.toString())
            }
        }
    }

    @Test fun decimalEditorsRoundTripCoordinatesAndValidateTheEntireEntry() {
        ActivityScenario.launch(OverrideActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                fun editor(locale: Locale): EditText {
                    val config = Configuration(activity.resources.configuration).apply { setLocale(locale) }
                    return EditText(ContextThemeWrapper(activity.createConfigurationContext(config), android.R.style.Theme_Material_Light))
                }
                val coordinate = editor(Locale.GERMANY)
                coordinate.setDecimalValue(-0.000000123456789, signed = true)
                assertEquals("-0,000000123456789", coordinate.text.toString())
                assertEquals(-0.000000123456789, requireNotNull(coordinate.decimalValueOrNull()), 0.0)
                coordinate.setText("-73.9857")
                assertEquals(-73.9857, requireNotNull(coordinate.decimalValueOrNull()), 0.0)
                for (invalid in listOf("1,2.3", "1,2x", "1 000", "NaN", "")) {
                    coordinate.setText(invalid)
                    assertNull("Invalid coordinate: $invalid", coordinate.decimalValueOrNull())
                }

                val speed = editor(Locale.forLanguageTag("ar-EG-u-nu-arab"))
                speed.setDecimalValue(5.0, signed = false)
                speed.setText("١٢٫٥")
                assertEquals(12.5, requireNotNull(speed.decimalValueOrNull()), 0.0)
                speed.setText("12.5")
                assertEquals(12.5, requireNotNull(speed.decimalValueOrNull()), 0.0)
            }
        }
    }

    @Test fun detailedWidgetKeepsTimerBetweenReadinessAndFooter() {
        ActivityScenario.launch(OverrideActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                for (sizeDp in listOf(250, 400)) {
                    val views = RemoteViews(activity.packageName, R.layout.widget_detailed)
                    views.setViewVisibility(R.id.widgetReduce, View.VISIBLE)
                    views.setViewVisibility(R.id.widgetExtend, View.VISIBLE)
                    val widget = views.apply(activity, FrameLayout(activity))
                    val size = (sizeDp * activity.resources.displayMetrics.density).toInt()
                    val spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
                    widget.measure(spec, spec)
                    widget.layout(0, 0, size, size)
                    val reduce = widget.findViewById<View>(R.id.widgetReduce)
                    val extend = widget.findViewById<View>(R.id.widgetExtend)
                    val row = reduce.parent as View
                    assertTrue(row.top >= widget.findViewById<View>(R.id.widgetReadiness).bottom)
                    assertTrue(row.bottom <= widget.findViewById<View>(R.id.widgetUpdated).top)
                    assertTrue("At ${sizeDp}dp the timer needs ${reduce.height}px, available ${row.height}px", row.height >= reduce.height)
                    assertTrue("Timer buttons must have equal widths", reduce.width > 0 && kotlin.math.abs(extend.width - reduce.width) <= 1)
                }
            }
        }
    }

    @Test fun damagedRouteUsesStorageFailurePathAndCanBeCleared() {
        // Instrumentation runs under the app UID. Give the route store its own writable
        // preference file so the fixture cannot replace a user's saved route.
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "test_route_" + java.util.UUID.randomUUID()
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                target.getSharedPreferences(file, mode)
        }
        val prefs = context.getSharedPreferences("route_playback", Context.MODE_PRIVATE)
        try {
            for (damaged in listOf("[{}]", "[{},{}]", "[[1,2],[1,3,0]]", """[["1",2,0],[1,3,0]]""")) {
                check(prefs.edit().putString("points", damaged).commit())
                assertThrows(IllegalStateException::class.java) { RoutePlayback.load(context) }
            }
            val gpx = "<gpx><rte><rtept lat='1' lon='2'/><rtept lat='1' lon='3'/></rte></gpx>"
            check(prefs.edit().putString("speed", "damaged").putBoolean("enabled", true).commit())
            RoutePlayback.Import(gpx.byteInputStream()).save(context)
            assertEquals(2, requireNotNull(RoutePlayback.load(context)).points.size)
            assertFalse(RoutePlayback.enabled(context))
            RoutePlayback.clear(context)
            assertNull(RoutePlayback.load(context))
        } finally {
            target.deleteSharedPreferences(file)
        }
    }
}
