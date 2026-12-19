package org.iosclone.keyboard.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.security.MessageDigest

/** One observed text copy: wall-clock timestamp plus a local change generation. */
data class ClipIdentity(val timestampMs: Long, val generation: Long)

/** How the current offer may be pasted. */
enum class ClipKind { ORDINARY, CODE, REDACTED }

/** Explicit quick-paste state: no offer, or one short-lived offer. */
sealed class ClipState {
    data object None : ClipState()
    data class Offer(
        val identity: ClipIdentity,
        val kind: ClipKind,
        /** Sanitized display-only preview for ordinary clips; null for code/redacted. */
        val preview: String?,
        /** Monotonic deadline ([SystemClock.elapsedRealtime] domain) of this copy. */
        val deadlineElapsedMs: Long
    ) : ClipState()
}

/** Thin seam over [ClipboardManager] so tests can count description vs payload reads. */
interface ClipboardSource {
    fun addListener(listener: ClipboardManager.OnPrimaryClipChangedListener)
    fun removeListener(listener: ClipboardManager.OnPrimaryClipChangedListener)
    fun primaryClipDescription(): ClipDescription?
    fun primaryClip(): ClipData?
    fun setPrimaryClip(clip: ClipData)
}

class AndroidClipboardSource(context: Context) : ClipboardSource {
    private val clipboard = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    override fun addListener(listener: ClipboardManager.OnPrimaryClipChangedListener) {
        try { clipboard?.addPrimaryClipChangedListener(listener) } catch (_: Exception) {}
    }
    override fun removeListener(listener: ClipboardManager.OnPrimaryClipChangedListener) {
        try { clipboard?.removePrimaryClipChangedListener(listener) } catch (_: Exception) {}
    }
    override fun primaryClipDescription(): ClipDescription? = try { clipboard?.primaryClipDescription } catch (_: Exception) { null }
    override fun primaryClip(): ClipData? = try { clipboard?.primaryClip } catch (_: Exception) { null }
    override fun setPrimaryClip(clip: ClipData) { try { clipboard?.setPrimaryClip(clip) } catch (_: Exception) {} }
}

/**
 * Clipboard observer and quick-paste state for the keyboard.
 *
 * Four independent paths:
 *  1. Observation/classification on clipboard change events only. Metadata
 *     ([ClipboardSource.primaryClipDescription]) is read first; the payload is
 *     fetched only for unflagged ordinary text in a known, non-masked context.
 *  2. History insertion happens exactly once per observed ordinary copy, on the
 *     listener event only, independent of the 120 s offer window and suggest setting.
 *  3. Offer display is metadata + optional sanitized preview + monotonic deadline;
 *     no full clip text or pasted-text cache is retained.
 *  4. Paste dispatch revalidates identity/context and uses [readVerifiedPayload]
 *     (single verified read) or the editor Paste action for redacted clips.
 */
class ClipboardManagerHelper(
    context: Context,
    private val source: ClipboardSource = AndroidClipboardSource(context),
    private val db: ClipboardDatabase = ClipboardDatabase(context),
    private val marker: ClipboardPrivacyMarker = ClipboardPrivacyMarker(context),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() },
    private val addClip: (String) -> Unit = { text -> db.addClip(text) }
) {
    /** True when the current field context is private/masked (password, incognito, no-learning). */
    var isMasked: () -> Boolean = { true }
    /** History setting; the helper additionally requires a known, non-masked ordinary copy. */
    var historyEnabled: () -> Boolean = { true }
    /** Whether offers may be shown (clipboard auto-suggest setting). */
    var suggestionsEnabled: () -> Boolean = { true }
    /** Emitted on the main thread whenever the visible offer changes (including None). */
    var onStateChanged: ((ClipState) -> Unit)? = null

    private data class Cached(
        val identity: ClipIdentity,
        val deadlineElapsedMs: Long,
        val provenanceKnown: Boolean,
        val kind: ClipKind,
        val preview: String? = null,
        val textDigest: ByteArray? = null,
        val tailDigest: ByteArray? = null,
        val tailLen: Int = 0,
        /** True when this copy was first seen masked/flagged/sensitive or marker-matched. */
        val noPayloadRead: Boolean = false
    )

    private var cached: Cached? = null
    private var state: ClipState = ClipState.None
    private var lastObservedTimestamp: Long = -1L
    private var generation: Long = 0L
    private var lastHistoryIdentity: ClipIdentity? = null
    private var contextKnown: Boolean = false
    private var listening: Boolean = false

    /** Test/diagnostic counters: no payload is transfered unless payloadReads increments. */
    var descriptionReads: Int = 0
        private set
    var payloadReads: Int = 0
        private set

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onPrimaryClipChanged() }

    /** Register the listener only. Pre-existing clipboard content is never imported or previewed. */
    fun startListening() {
        if (listening) return
        listening = true
        source.addListener(clipListener)
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        source.removeListener(clipListener)
    }

    /** Service calls this after the first field's privacy flags are established. */
    fun markContextKnown() {
        contextKnown = true
    }

    fun markContextUnknown() {
        contextKnown = false
    }

    fun resetCountersForTest() { descriptionReads = 0; payloadReads = 0 }

    /**
     * Re-evaluate the cached copy against current privacy/settings without reading the
     * payload or writing history. Also expires an offer whose monotonic deadline passed.
     */
    fun refresh() {
        try {
            val c = cached
            if (c == null) { publish(ClipState.None, null); return }
            if (!c.provenanceKnown) { publish(ClipState.None, c); return }
            if (elapsed() >= c.deadlineElapsedMs) { publish(ClipState.None, null); return }
            var cur = c
            val maskedNow = isMasked()
            val markerMatch = marker.read() == c.identity.timestampMs
            if (cur.kind != ClipKind.REDACTED && (maskedNow || markerMatch)) {
                if (maskedNow && !cur.noPayloadRead) marker.write(cur.identity.timestampMs)
                cur = cur.copy(kind = ClipKind.REDACTED, preview = null, textDigest = null, tailDigest = null, tailLen = 0, noPayloadRead = true)
                cached = cur
            }
            if (!suggestionsEnabled()) { publish(ClipState.None, cur); return }
            publish(ClipState.Offer(cur.identity, cur.kind, cur.preview, cur.deadlineElapsedMs), cur)
        } catch (e: Exception) {
            Log.w(TAG, "Error refreshing clipboard state")
        }
    }

    /** Re-evaluate after a field/privacy/setting change (never reads payload). */
    fun onContextChanged() = refresh()

    /** Current explicit state after checking expiry and context. */
    fun snapshot(): ClipState {
        val s = state
        if (s is ClipState.Offer && elapsed() >= s.deadlineElapsedMs) {
            refresh()
            return if (state is ClipState.Offer) state else ClipState.None
        }
        return state
    }

    private fun publish(newState: ClipState, newCache: Cached?) {
        cached = newCache
        if (newState == state) return
        state = newState
        onStateChanged?.invoke(newState)
    }

    private fun onPrimaryClipChanged() {
        try {
            val now = clock()
            val desc = source.primaryClipDescription()
            descriptionReads++
            if (desc == null || !isTextMime(desc)) {
                lastObservedTimestamp = -1L
                emitNone(clearCache = true)
                return
            }
            val ts = desc.timestamp
            if (ts <= 0L || ts < MIN_PLAUSIBLE_CLIP_TIME_MS || ts > now) {
                emitNone(clearCache = true)
                return
            }
            // A repeated classification notification for the same copy: no generation bump,
            // no history insert; only re-evaluate context/privacy from cached metadata.
            if (ts == lastObservedTimestamp) {
                refresh()
                return
            }
            lastObservedTimestamp = ts
            generation++
            val identity = ClipIdentity(ts, generation)
            val age = now - ts
            val remaining = (OFFER_FOR_MS - age).coerceAtLeast(0L)
            val deadline = elapsed() + remaining
            val provenanceKnown = contextKnown

            if (!provenanceKnown) {
                // Fail closed: copy observed before any field context is known.
                marker.write(ts)
                lastHistoryIdentity = identity
                cached = Cached(identity, deadline, provenanceKnown = false, kind = ClipKind.REDACTED, noPayloadRead = true)
                publish(ClipState.None, cached)
                return
            }

            val flagged = isSensitive(desc)
            val maskedNow = isMasked()
            val markerMatch = marker.read() == ts
            if (flagged || maskedNow || markerMatch) {
                if (flagged || maskedNow) marker.write(ts)
                lastHistoryIdentity = identity
                cached = Cached(identity, deadline, provenanceKnown = true, kind = ClipKind.REDACTED, noPayloadRead = true)
                refresh()
                return
            }

            // No history and no offer can be produced from this copy: do not read payload.
            if (!historyEnabled() && (!suggestionsEnabled() || remaining <= 0L)) {
                lastHistoryIdentity = identity
                cached = Cached(identity, deadline, provenanceKnown = true, kind = ClipKind.REDACTED, noPayloadRead = true)
                refresh()
                return
            }

            val raw = readVerifiedPayloadInternal(identity, expectedKind = null)
            if (raw == null) {
                lastHistoryIdentity = identity
                emitNone(clearCache = true)
                return
            }
            val trimmed = trimUnicode(raw)
            if (trimmed.isEmpty() || raw.length > MAX_CLIP_CHARS) {
                lastHistoryIdentity = identity
                emitNone(clearCache = true)
                return
            }
            val codeLike = isCodeLike(trimmed)
            val ordinary = !codeLike
            // History insertion exactly once per observed copy, listener path only.
            if (lastHistoryIdentity != identity) {
                lastHistoryIdentity = identity
                if (ordinary && historyEnabled() && !isMasked() && !flagged) {
                    try { addClip(raw) } catch (_: Exception) {}
                }
            }
            if (ordinary) {
                val preview = sanitizePreview(raw)
                val digest = sha256(raw)
                val tailLen = minOf(TAIL_DIGEST_CHARS, raw.length)
                val tailDigest = sha256(raw.takeLast(tailLen))
                cached = Cached(identity, deadline, provenanceKnown = true, kind = ClipKind.ORDINARY,
                    preview = preview, textDigest = digest, tailDigest = tailDigest, tailLen = tailLen)
            } else {
                cached = Cached(identity, deadline, provenanceKnown = true, kind = ClipKind.CODE)
            }
            refresh()
        } catch (e: Exception) {
            // Never log clip contents or the exception message (it may contain them).
            Log.w(TAG, "Error observing primary clip")
            emitNone(clearCache = true)
        }
    }

    private fun emitNone(clearCache: Boolean) {
        if (clearCache) cached = null
        publish(ClipState.None, cached)
    }

    /**
     * Verify metadata of the current primary clip against [identity] and the expected
     * kind, without reading the payload. Used at tap time and before verified reads.
     */
    fun metadataMatches(identity: ClipIdentity, expectedKind: ClipKind): Boolean {
        val desc = source.primaryClipDescription()
        descriptionReads++
        if (desc == null || !isTextMime(desc)) return false
        if (desc.timestamp != identity.timestampMs) return false
        val flagged = isSensitive(desc)
        val maskedNow = isMasked()
        val markerMatch = marker.read() == identity.timestampMs
        return when (expectedKind) {
            ClipKind.ORDINARY, ClipKind.CODE -> !flagged && !maskedNow && !markerMatch
            ClipKind.REDACTED -> flagged || maskedNow || markerMatch
        }
    }

    /**
     * Single verified read used for classification and paste. Reads the payload once,
     * verifies the returned [ClipData]'s own description/timestamp/mime/sensitivity,
     * requires exactly one text item with no URI or Intent, and never coerces anything.
     */
    fun readVerifiedPayload(identity: ClipIdentity, expectedKind: ClipKind): String? {
        if (expectedKind == ClipKind.REDACTED) return null
        val c = cached ?: return null
        if (!c.provenanceKnown || c.identity != identity) return null
        if (c.kind != expectedKind) return null
        if (!metadataMatches(identity, expectedKind)) return null
        return readVerifiedPayloadInternal(identity, expectedKind)
    }

    private fun readVerifiedPayloadInternal(identity: ClipIdentity, expectedKind: ClipKind?): String? {
        val pre = source.primaryClipDescription()
        descriptionReads++
        if (pre == null || !isTextMime(pre) || pre.timestamp != identity.timestampMs) return null
        if (isSensitive(pre)) return null
        if (isMasked()) return null
        if (marker.read() == identity.timestampMs) return null
        val clip = source.primaryClip() ?: return null
        payloadReads++
        val returned = clip.description
        if (returned == null || !isTextMime(returned) || returned.timestamp != identity.timestampMs) return null
        if (isSensitive(returned)) return null
        if (clip.itemCount != 1) return null
        val item = clip.getItemAt(0) ?: return null
        if (item.uri != null || item.intent != null) return null
        val raw = try { item.text?.toString() } catch (_: Exception) { null } ?: return null
        if (raw.isEmpty() || raw.length > MAX_CLIP_CHARS) return null
        val trimmed = trimUnicode(raw)
        if (trimmed.isEmpty()) return null
        val codeLike = isCodeLike(trimmed)
        when (expectedKind) {
            ClipKind.ORDINARY -> if (codeLike) return null
            ClipKind.CODE -> if (!codeLike) return null
            else -> {}
        }
        return raw
    }

    /** Metadata-only check for Translate's Paste button; never reads the payload. */
    fun canPasteForTranslate(): Boolean {
        if (isMasked()) return false
        val now = clock()
        val desc = source.primaryClipDescription()
        descriptionReads++
        if (desc == null || !isTextMime(desc) || isSensitive(desc)) return false
        val ts = desc.timestamp
        if (ts <= 0L || ts < MIN_PLAUSIBLE_CLIP_TIME_MS || ts > now) return false
        if (marker.read() == ts) return false
        return true
    }

    /**
     * Explicit Translate Paste: one verified read for unflagged, non-masked text.
     * Refuses flagged/private/masked/too-large text. Never inserts history.
     */
    fun readForTranslate(maxChars: Int): String? {
        if (isMasked()) return null
        val now = clock()
        val pre = source.primaryClipDescription()
        descriptionReads++
        if (pre == null || !isTextMime(pre) || isSensitive(pre)) return null
        val ts = pre.timestamp
        if (ts <= 0L || ts < MIN_PLAUSIBLE_CLIP_TIME_MS || ts > now) return null
        if (marker.read() == ts) return null
        val clip = source.primaryClip() ?: return null
        payloadReads++
        val returned = clip.description
        if (returned == null || !isTextMime(returned) || returned.timestamp != ts || isSensitive(returned)) return null
        if (clip.itemCount != 1) return null
        val item = clip.getItemAt(0) ?: return null
        if (item.uri != null || item.intent != null) return null
        val raw = try { item.text?.toString() } catch (_: Exception) { null } ?: return null
        if (raw.isEmpty() || raw.length > MAX_CLIP_CHARS || raw.length > maxChars) return null
        return raw
    }

    /** Consume the offer with [identity] (paste dispatched, or freshness invalidated). */
    fun consume(identity: ClipIdentity): Boolean {
        val c = cached ?: return false
        if (c.identity != identity) return false
        emitNone(clearCache = true)
        return true
    }

    /** Drawer/history paste: consume an ordinary offer whose full-text digest matches. */
    fun consumeIfTextMatches(text: String): Boolean {
        val c = cached ?: return false
        val d = c.textDigest ?: return false
        if (c.kind != ClipKind.ORDINARY) return false
        if (!MessageDigest.isEqual(d, sha256(text))) return false
        emitNone(clearCache = true)
        return true
    }

    /** App Paste menu: consume an ordinary offer whose last-64-characters digest matches. */
    fun consumeIfTailMatches(beforeCursor: String): Boolean {
        val c = cached ?: return false
        val d = c.tailDigest ?: return false
        if (c.kind != ClipKind.ORDINARY || c.tailLen <= 0) return false
        if (beforeCursor.length < c.tailLen) return false
        val tail = beforeCursor.takeLast(c.tailLen)
        if (!MessageDigest.isEqual(d, sha256(tail))) return false
        emitNone(clearCache = true)
        return true
    }

    // ------------------------------------------------------------------ history API

    fun getRecentClips(): List<ClipboardEntry> = db.getAllClips()
    fun pinClip(id: Long, isPinned: Boolean) = db.setPinned(id, isPinned)
    fun deleteClip(id: Long) = db.deleteClip(id)
    fun clearHistory() = db.clearAll()
    fun copyToClipboard(text: String) {
        source.setPrimaryClip(ClipData.newPlainText("Copied Text", text))
    }

    private fun isTextMime(description: ClipDescription): Boolean =
        description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)

    /** @see ClipDescription.EXTRA_IS_SENSITIVE; malformed extras fail closed as flagged. */
    private fun isSensitive(description: ClipDescription): Boolean {
        val extras = try { description.extras } catch (_: Exception) { return true } ?: return false
        val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else LEGACY_SENSITIVE_KEY
        try {
            if (!extras.containsKey(key) && !extras.containsKey(LEGACY_SENSITIVE_KEY)) return false
            val value = if (extras.containsKey(key)) extras.get(key) else extras.get(LEGACY_SENSITIVE_KEY)
            return when (value) {
                null -> true
                is Boolean -> value
                is String -> when (value.lowercase()) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> true // malformed -> flagged
                }
                is Number -> value.toDouble() != 0.0
                else -> true // malformed -> flagged
            }
        } catch (_: Exception) {
            return true
        }
    }

    // ------------------------------------------------------------------ test access

    /** Simulate a system clipboard-listener notification (tests). */
    fun onClipboardChangedForTest() = onPrimaryClipChanged()

    fun stateForTest(): ClipState = state

    companion object {
        private const val TAG = "ClipboardManagerHelper"
        const val MAX_CLIP_CHARS = 100_000
        const val OFFER_FOR_MS = 120_000L
        const val PREVIEW_MAX_CODE_POINTS = 160
        const val TAIL_DIGEST_CHARS = 64
        private const val MIN_PLAUSIBLE_CLIP_TIME_MS = 946_684_800_000L // 2000-01-01Z
        private const val LEGACY_SENSITIVE_KEY = "android.content.extra.IS_SENSITIVE"
        private val SEPARATORS = setOf(0x20, 0xA0, 0x202F, 0x2D)

        private fun sha256(text: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

        private fun isUnicodeWhitespace(cp: Int): Boolean =
            Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0xFEFF

        /** Trim outer Unicode whitespace (incl. NBSP and narrow NBSP) for classification only. */
        internal fun trimUnicode(s: String): String {
            val cps = s.codePoints().toArray()
            var start = 0
            var end = cps.size
            while (start < end && isUnicodeWhitespace(cps[start])) start++
            while (end > start && isUnicodeWhitespace(cps[end - 1])) end--
            return String(cps, start, end - start)
        }

        private fun isDecimalDigit(cp: Int): Boolean =
            Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER.toInt() && Character.digit(cp, 10) in 0..9

        /**
         * Explicit quick-paste code-like heuristic (not general secret detection):
         *  - 4–8 contiguous Unicode decimal digits (leading zeros allowed), or
         *  - two groups of 3–4 decimal digits separated by exactly one allowed separator
         *    (space, NBSP, narrow NBSP or hyphen-minus).
         */
        internal fun isCodeLike(trimmed: String): Boolean {
            val cps = trimmed.codePoints().toArray()
            if (cps.isEmpty()) return false
            if (cps.all { isDecimalDigit(it) }) return cps.size in 4..8
            var i = 0
            var first = 0
            while (i < cps.size && isDecimalDigit(cps[i])) { first++; i++ }
            if (first !in 3..4 || i >= cps.size || cps[i] !in SEPARATORS) return false
            i++ // exactly one separator
            if (i < cps.size && cps[i] in SEPARATORS) return false
            var second = 0
            while (i < cps.size && isDecimalDigit(cps[i])) { second++; i++ }
            return second in 3..4 && i == cps.size
        }

        /** Display-only ordinary preview: neutralize controls/bidi, collapse whitespace, cap 160 code points. */
        internal fun sanitizePreview(raw: String): String {
            val out = StringBuilder()
            var cpCount = 0
            var pendingSpace = false
            var i = 0
            while (i < raw.length) {
                val cp = raw.codePointAt(i)
                i += Character.charCount(cp)
                val type = Character.getType(cp)
                val neutralize = Character.isISOControl(cp) || type == Character.FORMAT.toInt() ||
                    cp == 0x2028 || cp == 0x2029 || isUnicodeWhitespace(cp)
                if (neutralize) {
                    if (out.isNotEmpty()) pendingSpace = true
                    continue
                }
                if (pendingSpace) {
                    if (cpCount >= PREVIEW_MAX_CODE_POINTS) break
                    out.append(' ')
                    pendingSpace = false
                    cpCount++
                }
                if (cpCount >= PREVIEW_MAX_CODE_POINTS) break
                out.appendCodePoint(cp)
                cpCount++
            }
            return out.toString()
        }
    }
}
