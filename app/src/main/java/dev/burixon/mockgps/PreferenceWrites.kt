package dev.burixon.mockgps

import android.content.SharedPreferences

/** Persist a transaction before its caller acts on it. Propagate disk failures to the caller. */
internal inline fun SharedPreferences.commitChanges(
    failureMessage: String = "Preference storage unavailable",
    changes: SharedPreferences.Editor.() -> Unit,
) {
    val editor = edit()
    editor.changes()
    check(editor.commit()) { failureMessage }
}
