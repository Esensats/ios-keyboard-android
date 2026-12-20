package org.iosclone.keyboard.debugtools

import android.content.Context
import java.io.File

/**
 * Debug-only mode control shared between the synthetic editor activity (separate process)
 * and the synthetic AutofillService (main process). Stores only a mode name; never data.
 */
object SyntheticAutofillMode {
    const val INLINE = "inline"
    const val PINNED = "pinned"
    const val SINGLE = "single"
    const val AUTH = "auth"
    const val CLASSIC = "classic"

    private fun file(context: Context) = File(context.filesDir, "synthetic_autofill_mode")

    fun write(context: Context, mode: String) {
        try {
            val dir = context.filesDir
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "synthetic_autofill_mode.tmp")
            tmp.writeText(mode, Charsets.US_ASCII)
            if (!tmp.renameTo(file(context))) { file(context).writeText(mode, Charsets.US_ASCII); tmp.delete() }
        } catch (_: Exception) {}
    }

    fun read(context: Context): String = try {
        val f = file(context)
        val t = if (f.exists()) f.readText(Charsets.US_ASCII).trim() else ""
        t.ifEmpty { INLINE }
    } catch (_: Exception) { INLINE }
}
