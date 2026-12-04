package dev.burixon.mockgps

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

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
            check(prefs.edit().putString("points", "[{}]").commit())
            assertThrows(IllegalStateException::class.java) { RoutePlayback.load(context) }
            RoutePlayback.clear(context)
            assertNull(RoutePlayback.load(context))
        } finally {
            target.deleteSharedPreferences(file)
        }
    }
}
