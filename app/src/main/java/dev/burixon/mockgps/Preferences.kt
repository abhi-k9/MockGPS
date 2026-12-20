package dev.burixon.mockgps

import android.annotation.SuppressLint
import android.content.SharedPreferences

/** Persist a transaction before its caller acts on it. Propagate disk failures to the caller. */
// AndroidX edit(commit = true) discards the Boolean result that these callers need.
@SuppressLint("UseKtx")
internal inline fun SharedPreferences.commitChanges(
    failureMessage: String = "Preference storage unavailable",
    changes: SharedPreferences.Editor.() -> Unit,
) {
    val editor = edit()
    editor.changes()
    check(editor.commit()) { failureMessage }
}

/** Missing keys use the getter's default. An incompatible stored type can require a safer value. */
internal inline fun <T> readPreference(onTypeMismatch: T, read: () -> T): T =
    try { read() } catch (_: ClassCastException) { onTypeMismatch }
