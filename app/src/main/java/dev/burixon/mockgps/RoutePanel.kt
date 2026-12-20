package dev.burixon.mockgps

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Executors

/** Owns the activity’s GPX import worker. [close] discards outstanding results when the screen is destroyed. */
internal class RoutePanel(private val activity: AppCompatActivity, private val changed: () -> Unit) {
    private val worker = Executors.newSingleThreadExecutor()
    private var closed = false
    private var cancellation: CancellationSignal? = null
    val importing: Boolean get() = cancellation != null
    fun show(import: () -> Unit) {
        if (closed || importing) return
        val route = try {
            RoutePlayback.load(activity)
        } catch (_: RuntimeException) {
            MaterialAlertDialogBuilder(activity).setTitle(R.string.route_playback)
                .setMessage(R.string.saved_route_unreadable)
                .setPositiveButton(R.string.import_gpx) { _, _ -> import() }
                .setNeutralButton(R.string.delete_route) { _, _ -> deleteRoute() }
                .setNegativeButton(android.R.string.cancel, null).show()
            return
        }
        val options = listOf(activity.getString(R.string.import_gpx)) + if (route != null) listOf(
            activity.getString(if (RoutePlayback.enabled(activity)) R.string.disable_route else R.string.enable_route),
            activity.getString(R.string.delete_route)) else emptyList()
        MaterialAlertDialogBuilder(activity).setTitle(R.string.route_playback)
            .setItems(options.toTypedArray()) { _, index ->
                when (index) {
                    0 -> import()
                    1 -> if (RoutePlayback.enabled(activity)) update {
                        ControlCenter.forceReal(activity)
                        RoutePlayback.disable(activity)
                    } else configure()
                    2 -> deleteRoute()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun deleteRoute() {
        MaterialAlertDialogBuilder(activity).setTitle(R.string.delete_route)
            .setMessage(R.string.confirm_delete_route)
            .setPositiveButton(R.string.delete) { _, _ -> update {
                ControlCenter.forceReal(activity)
                RoutePlayback.clear(activity)
            } }.setNegativeButton(android.R.string.cancel, null).show()
    }

    fun importRoute(uri: Uri) {
        if (closed || importing) return
        val signal = CancellationSignal()
        cancellation = signal
        changed()
        worker.execute {
            val result = runCatching {
                // OpenDocument returns a provider grant. Never treat a picker result as a local path.
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                val file = activity.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                requireNotNull(file).use {
                    require(it.length <= dev.burixon.mockgps.core.GpxRoute.MAX_BYTES)
                    it.createInputStream().use { stream -> RoutePlayback.Import(stream) }
                }
            }
            activity.runOnUiThread {
                cancellation = null
                if (closed || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                val imported = result.getOrNull()
                if (imported == null) {
                    changed()
                    Toast.makeText(activity, R.string.invalid_route, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                update {
                    ControlCenter.forceReal(activity)
                    imported.save(activity)
                    Toast.makeText(activity, R.string.route_imported, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private fun configure() {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.route_speed)
            contentDescription = hint
            setDecimalValue(5.0, signed = false)
            selectAll()
        }
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(R.string.enable_route).setMessage(R.string.route_description)
            .setView(input).setPositiveButton(R.string.enable_route, null).setNegativeButton(android.R.string.cancel, null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val speed = input.decimalValueOrNull()
                if (speed == null || speed !in 0.36..360.0) input.error = activity.getString(R.string.invalid_route_speed)
                else update {
                    // The editor accepts km/h. RoutePlan measures distances in metres and speed in m/s.
                    ControlCenter.enableRoute(activity, (speed / 3.6).coerceIn(0.1, 100.0))
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
    private fun update(action: () -> Unit) {
        try {
            action()
        } catch (_: RuntimeException) {
            Toast.makeText(activity, R.string.local_storage_unavailable, Toast.LENGTH_LONG).show()
        }
        changed()
    }
    fun close() {
        closed = true
        cancellation?.cancel()
        worker.shutdownNow()
    }
}
