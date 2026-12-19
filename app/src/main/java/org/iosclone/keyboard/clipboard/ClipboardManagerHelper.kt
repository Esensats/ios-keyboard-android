package org.iosclone.keyboard.clipboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.util.Log

class ClipboardManagerHelper(private val context: Context) {

    /** A recent text clip that the keyboard may offer to paste. */
    sealed class Offer {
        abstract val remainingMs: Long

        /** Ordinary clip content, safe to show in the suggestion strip. */
        data class Text(val text: String, override val remainingMs: Long) : Offer()

        /** Sensitive clip: offered only as a generic, redacted Paste action. */
        data class Sensitive(override val remainingMs: Long) : Offer()
    }

    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val db = ClipboardDatabase(context)

    var onNewClipAvailable: ((Offer) -> Unit)? = null

    /** When false, copies are not saved to the history (quick paste still works). */
    var historyEnabled: () -> Boolean = { true }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        checkCurrentClip()
    }

    fun startListening() {
        clipboard?.addPrimaryClipChangedListener(clipListener)
        checkCurrentClip()
    }

    fun stopListening() {
        clipboard?.removePrimaryClipChangedListener(clipListener)
    }

    /** Re-check the current clipboard (used after changing it in tests). */
    fun refresh() {
        checkCurrentClip()
    }

    fun getRecentClips(): List<ClipboardEntry> {
        return db.getAllClips()
    }

    fun pinClip(id: Long, isPinned: Boolean) {
        db.setPinned(id, isPinned)
    }

    fun deleteClip(id: Long) {
        db.deleteClip(id)
    }

    fun clearHistory() {
        db.clearAll()
    }

    fun copyToClipboard(text: String) {
        val clip = android.content.ClipData.newPlainText("Copied Text", text)
        clipboard?.setPrimaryClip(clip)
    }

    private fun checkCurrentClip() {
        try {
            val clipData = clipboard?.primaryClip ?: return
            if (clipData.itemCount <= 0) return
            val description = clipboard?.primaryClipDescription ?: return
            val isText = description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
            if (!isText) return

            val now = System.currentTimeMillis()
            val age = clipAgeMs(description, now)
            val recent = age != null && age in 0..OFFER_FOR_MS
            val remaining = if (recent) OFFER_FOR_MS - age!! else 0L

            if (isSensitive(description)) {
                // Never save or expose sensitive contents. Only note that a recent text
                // clip exists, so the bar can offer a generic, short-lived Paste action.
                val text = clipData.getItemAt(0)?.text?.toString()?.trim() ?: return
                if (text.isEmpty() || text.length > MAX_CLIP_CHARS) return
                if (recent) onNewClipAvailable?.invoke(Offer.Sensitive(remaining))
                return
            }

            val text = clipData.getItemAt(0)?.text?.toString()?.trim() ?: return
            // Long copies too (keys, articles, code): up to 100k characters, well under
            // the 2 MB a database row can return.
            if (text.isEmpty() || text.length > MAX_CLIP_CHARS) return
            if (historyEnabled()) db.addClip(text)
            // Offered in the bar only if it was copied just now (iOS), not an old clip still
            // sitting in the clipboard when the keyboard starts.
            if (recent) onNewClipAvailable?.invoke(Offer.Text(text, remaining))
        } catch (e: Exception) {
            // Never log clip contents or the exception message (it may contain them).
            Log.w("ClipboardManagerHelper", "Error checking primary clip")
        }
    }

    /** Age of a clip in the wall-clock domain shared with [ClipDescription.getTimestamp]. */
    private fun clipAgeMs(description: ClipDescription, now: Long): Long? {
        val copiedAt = description.timestamp
        if (copiedAt <= 0L) return null
        // Reject timestamps before 2000 (this also rejects a monotonic uptime value).
        if (copiedAt < MIN_PLAUSIBLE_CLIP_TIME_MS) return null
        // A future timestamp cannot be a fresh copy; do not offer it.
        if (copiedAt > now) return null
        return now - copiedAt
    }

    private fun isSensitive(description: ClipDescription): Boolean {
        val extras = try { description.extras } catch (_: Exception) { null } ?: return false
        for (key in SENSITIVE_KEYS) {
            try {
                if (!extras.containsKey(key)) continue
                val value = extras.get(key) ?: continue
                val sensitive = when (value) {
                    is Boolean -> value
                    is String -> value.equals("true", ignoreCase = true) || value == "1"
                    is Number -> value.toInt() != 0
                    else -> false
                }
                if (sensitive) return true
            } catch (_: Exception) {
                // Malformed extras on some vendors: treat as not marked, never crash.
            }
        }
        return false
    }

    companion object {
        /** Longest copy kept in the history and offered for pasting. */
        const val MAX_CLIP_CHARS = 100_000
        /** How long after copying the bar offers to paste it. */
        const val OFFER_FOR_MS = 120_000L

        /** 2000-01-01T00:00:00Z: earlier timestamps are not wall-clock copy times. */
        private const val MIN_PLAUSIBLE_CLIP_TIME_MS = 946_684_800_000L

        /**
         * [ClipDescription.EXTRA_IS_SENSITIVE] (API 33+) and its string-key equivalent
         * for apps compiled against older SDKs.
         */
        private val SENSITIVE_KEYS = listOf(
            ClipDescription.EXTRA_IS_SENSITIVE,
            "android.content.extra.IS_SENSITIVE"
        )
    }
}
