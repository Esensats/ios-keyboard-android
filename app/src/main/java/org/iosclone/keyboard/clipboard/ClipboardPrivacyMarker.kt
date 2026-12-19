package org.iosclone.keyboard.clipboard

import android.content.Context
import java.io.File

/**
 * Non-content exclusion marker for private/sensitive clipboard copies.
 *
 * The file lives in [Context.getNoBackupFilesDir], so Android's Auto Backup, FullBackup and
 * ShareSetup never export it. It stores only the wall-clock timestamp of the last private
 * copy (a Long), never clip text. After a process restart a clipboard description with the
 * same timestamp is treated as private again and its payload is never read.
 */
class ClipboardPrivacyMarker(context: Context) {
    private val dir: File = context.applicationContext.noBackupFilesDir
    private val file: File get() = File(dir, FILE_NAME)

    /** Last recorded private timestamp, or 0 when none / unreadable. */
    fun read(): Long {
        return try {
            val f = file
            if (!f.exists()) return 0L
            val text = f.readText(Charsets.US_ASCII).trim()
            text.toLongOrNull()?.takeIf { it > 0L } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    /** Record the timestamp of a private/sensitive copy (never any content). */
    fun write(timestampMs: Long) {
        if (timestampMs <= 0L) return
        try {
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(timestampMs.toString(), Charsets.US_ASCII)
            if (!tmp.renameTo(file)) {
                file.writeText(timestampMs.toString(), Charsets.US_ASCII)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Fail closed elsewhere: startup observation stays disabled and nothing is read.
        }
    }

    fun clear() {
        try { file.delete(); File(dir, "$FILE_NAME.tmp").delete() } catch (_: Exception) {}
    }

    fun pathForTest(): File = file

    companion object {
        const val FILE_NAME = "clip_guard"
    }
}
