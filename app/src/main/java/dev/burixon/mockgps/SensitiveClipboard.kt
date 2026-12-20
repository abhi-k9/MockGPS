package dev.burixon.mockgps

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast

/** Mark copied values as sensitive and clear a matching clip after a minute if Android permits access. */
internal object SensitiveClipboard {
    fun copy(context: Context, label: String, value: String): Boolean {
        val clipboard = context.applicationContext.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(label, value)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        try {
            clipboard.setPrimaryClip(clip)
        } catch (_: RuntimeException) {
            Toast.makeText(context, R.string.copy_failed, Toast.LENGTH_SHORT).show()
            return false
        }
        Handler(Looper.getMainLooper()).postDelayed({
            // Best effort: background clipboard access is restricted on some Android versions.
            try {
                val current = clipboard.primaryClip
                if (current?.let { it.itemCount == 1 && it.description.label == label && it.getItemAt(0).text == value } == true)
                    clipboard.clearPrimaryClip()
            } catch (_: RuntimeException) { EventHistory.record("CLIPBOARD_CLEANUP_FAILED") }
        }, 60_000)
        return true
    }
}
