package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.clipboard.ClipState
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.clipboard.ClipboardPrivacyMarker
import org.iosclone.keyboard.clipboard.ClipboardSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Clipboard v2: metadata-first observation, identity/deadline, once-only history, markers, digests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardHelperV2Test {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val marker by lazy { ClipboardPrivacyMarker(ctx) }
    private val now = 1_800_000_000_000L

    private class FakeSource : ClipboardSource {
        var desc: ClipDescription? = null
        var clip: ClipData? = null
        var listeners = ArrayList<ClipboardManager.OnPrimaryClipChangedListener>()
        var descCalls = 0
        var clipCalls = 0
        override fun addListener(listener: ClipboardManager.OnPrimaryClipChangedListener) { listeners += listener }
        override fun removeListener(listener: ClipboardManager.OnPrimaryClipChangedListener) { listeners -= listener }
        override fun primaryClipDescription(): ClipDescription? { descCalls++; return desc }
        override fun primaryClip(): ClipData? { clipCalls++; return clip }
        override fun setPrimaryClip(clip: ClipData) { this.clip = clip; this.desc = clip.description }
        fun fire() { for (l in listeners.toList()) l.onPrimaryClipChanged() }
    }

    private fun setTimestamp(d: ClipDescription, ts: Long) {
        try {
            ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(d, ts)
        } catch (_: Exception) {
            val f = ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
            f.setLong(d, ts)
        }
    }

    private fun plainClip(text: String, ts: Long, sensitive: Any? = null, includeKey: Boolean = false): ClipData {
        val d = ClipDescription("test", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN))
        setTimestamp(d, ts)
        if (includeKey || sensitive != null) {
            val extras = PersistableBundle()
            val key = ClipDescription.EXTRA_IS_SENSITIVE
            when (sensitive) {
                is Boolean -> extras.putBoolean(key, sensitive)
                is String -> extras.putString(key, sensitive)
                is Int -> extras.putInt(key, sensitive)
                is Double -> extras.putDouble(key, sensitive)
                null -> extras.putString(key, null)
            }
            d.extras = extras
        }
        return ClipData(d, ClipData.Item(text))
    }

    private class Fixture(
        val source: FakeSource,
        val helper: ClipboardManagerHelper,
        val history: MutableList<String>,
        var masked: Boolean = false,
        var copyProtected: Boolean = false,
        var suggest: Boolean = true,
        var historyOn: Boolean = true,
        var contextKnown: Boolean = true
    )

    private var elapsedVar = 0L

    private fun fixture(masked: Boolean = false, suggest: Boolean = true, historyOn: Boolean = true, contextKnown: Boolean = true): Fixture {
        marker.clear()
        val source = FakeSource()
        val history = ArrayList<String>()
        elapsedVar = 1000L
        val h = ClipboardManagerHelper(
            context = ctx,
            source = source,
            marker = marker,
            clock = { now },
            elapsed = { elapsedVar },
            addClip = { history += it }
        )
        val f = Fixture(source = source, helper = h, history = history, masked = masked, suggest = suggest, historyOn = historyOn, contextKnown = contextKnown)
        h.isMasked = { f.masked }
        h.isCopyContextProtected = { f.masked || f.copyProtected }
        h.suggestionsEnabled = { f.suggest }
        h.historyEnabled = { f.historyOn }
        if (contextKnown) h.markContextKnown()
        h.startListening()
        return f
    }

    private fun ordinary(f: Fixture, text: String, ts: Long = now - 5_000L) {
        val clip = plainClip(text, ts)
        f.source.desc = clip.description
        f.source.clip = clip
        f.source.descCalls = 0
        f.source.clipCalls = 0
        f.source.fire()
    }

    @Before fun clean() { marker.clear(); elapsedVar = 0 }

    @Test fun startupIsFailClosedAndDoesNotObservePreExistingClipboard() {
        val source = FakeSource()
        val clip = plainClip("pre-existing", now - 1000)
        source.desc = clip.description
        source.clip = clip
        val history = ArrayList<String>()
        val h = ClipboardManagerHelper(ctx, source, marker = marker, clock = { now }, elapsed = { elapsedVar }, addClip = { history += it })
        h.isMasked = { false }; h.suggestionsEnabled = { true }; h.historyEnabled = { true }
        h.startListening()
        assertTrue(h.snapshot() is ClipState.None)
        assertNull(h.readVerifiedPayload(org.iosclone.keyboard.clipboard.ClipIdentity(now - 1000, 1), ClipKind.ORDINARY))
        h.refresh()
        assertEquals(0, source.descCalls)
        assertEquals(0, source.clipCalls)
        assertEquals(1, source.listeners.size)
        assertTrue(history.isEmpty())
    }

    @Test fun eventBeforeFieldContextIsFailClosedThenNewCopyRecovers() {
        val f = fixture(contextKnown = false)
        ordinary(f, "before field")
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertEquals(0, f.source.clipCalls)
        assertTrue(f.history.isEmpty())
        assertEquals(now - 5_000L, marker.read())
        f.helper.markContextKnown()
        f.helper.onContextChanged()
        assertTrue("copy seen before field context is never previewed", f.helper.snapshot() is ClipState.None)
        ordinary(f, "after field", ts = now - 4_000L)
        val offer = f.helper.snapshot() as ClipState.Offer
        assertEquals(ClipKind.ORDINARY, offer.kind)
        assertEquals("after field", offer.preview)
        assertEquals(listOf("after field"), f.history)
    }

    @Test fun metadataFirstNeverReadsPayloadForFlaggedMaskedUnsupportedOrInvalidTimestamp() {
        val f = fixture()
        // Flagged sensitive: payload never fetched, redacted offer, marker timestamp only, no history.
        val flagged = plainClip("secret-value", now - 1000, sensitive = true)
        f.source.desc = flagged.description; f.source.clip = flagged; f.source.fire()
        assertEquals(0, f.source.clipCalls)
        assertEquals(0, f.helper.payloadReads)
        val redacted = f.helper.snapshot() as ClipState.Offer
        assertEquals(ClipKind.REDACTED, redacted.kind)
        assertNull(redacted.preview)
        assertTrue(f.history.isEmpty())
        assertEquals((now - 1000).toString(), marker.pathForTest().readText())

        // Masked private field: payload never fetched.
        f.masked = true
        ordinary(f, "private-copy", ts = now - 2000)
        assertEquals(0, f.source.clipCalls)
        assertEquals(ClipKind.REDACTED, (f.helper.snapshot() as ClipState.Offer).kind)
        assertNull((f.helper.snapshot() as ClipState.Offer).preview)
        assertTrue(f.history.isEmpty())

        // Unsupported MIME: explicit None, no payload.
        f.masked = false
        f.source.desc = ClipDescription("img", arrayOf("image/png")).also { setTimestamp(it, now - 3000) }
        f.source.clip = plainClip("ignored", now - 3000)
        f.source.clipCalls = 0; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertEquals(0, f.source.clipCalls)

        // Invalid timestamps (future, old, zero): explicit None, no payload/history.
        for (ts in listOf(now + 60_000, 0L, 1_000L)) {
            val c = plainClip("bad-ts-$ts", ts)
            f.source.desc = c.description; f.source.clip = c; f.source.clipCalls = 0; f.source.fire()
            assertTrue(f.helper.snapshot() is ClipState.None)
            assertEquals(0, f.source.clipCalls)
        }
        assertTrue(f.history.isEmpty())
    }

    @Test fun sensitiveFlagParsesBooleanStringNumberAndMalformedFailClosed() {
        val flagged = listOf<Any?>(true, "true", "TRUE", "1", 1, 2, "banana", null, 0.5)
        for (v in flagged) {
            val f = fixture()
            val c = plainClip("value", now - 1000, sensitive = v, includeKey = v == null)
            f.source.desc = c.description; f.source.clip = c; f.source.fire()
            assertEquals("flagged $v", 0, f.helper.payloadReads)
            assertEquals(ClipKind.REDACTED, (f.helper.snapshot() as ClipState.Offer).kind)
        }
        for (v in listOf<Any?>(false, "false", "0", 0)) {
            val f = fixture()
            val c = plainClip("ordinary value", now - 1000, sensitive = v)
            f.source.desc = c.description; f.source.clip = c; f.source.fire()
            assertEquals("unflagged $v", 1, f.helper.payloadReads)
            assertEquals(ClipKind.ORDINARY, (f.helper.snapshot() as ClipState.Offer).kind)
        }
        // Malformed extras object (getter throws) fails closed as flagged.
        val f = fixture()
        val badDesc = object : ClipDescription("test", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)) {
            override fun getExtras(): PersistableBundle = throw IllegalStateException("bad extras")
        }
        f.source.desc = badDesc
        f.source.clip = plainClip("secret", now - 1000)
        f.source.clipCalls = 0
        f.source.fire()
        assertEquals(0, f.source.clipCalls)
        assertTrue(f.history.isEmpty())
    }

    @Test fun historyIsInsertedOncePerObservedCopyIndependentOfWindowAndSuggestSetting() {
        val f = fixture(suggest = false, historyOn = true)
        f.source.desc = plainClip("old but valid", now - 121_000).description
        val clip = plainClip("old but valid", now - 121_000)
        f.source.desc = clip.description; f.source.clip = clip
        f.source.fire()
        assertTrue("no offer after 120s", f.helper.snapshot() is ClipState.None)
        assertEquals("history still inserted once", listOf("old but valid"), f.history)
        // Repeated same-timestamp notification: no extra history, no extra payload read.
        val payloadReads = f.helper.payloadReads
        f.source.fire()
        assertEquals(payloadReads, f.helper.payloadReads)
        assertEquals(1, f.history.size)
        // Refresh/tap never insert history.
        f.helper.refresh(); f.helper.onContextChanged(); f.helper.snapshot()
        assertEquals(1, f.history.size)
        // Fresh copy of identical text is a new identity and inserts once more.
        ordinary(f, "old but valid", ts = now - 2_000)
        assertEquals(2, f.history.size)
        // Private/masked never saves even with history enabled.
        f.masked = true
        ordinary(f, "private history", ts = now - 1_000)
        assertEquals(2, f.history.size)
    }

    @Test fun verifiedReadRejectsRacesMultiItemUriIntentAndMismatchedReturnedDescription() {
        val f = fixture()
        // Race: description timestamp A, returned clip description timestamp B.
        val descA = plainClip("race A", now - 1000).description
        val clipB = plainClip("race B", now - 999)
        f.source.desc = descA; f.source.clip = clipB; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertTrue(f.history.isEmpty())

        // Returned description marked sensitive (flags changed between calls).
        val d1 = plainClip("first", now - 1500).description
        val flagged = plainClip("second", now - 1500, sensitive = true)
        f.source.desc = d1; f.source.clip = flagged; f.source.clipCalls = 0; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertTrue(f.history.isEmpty())

        // Multi-item rejected.
        val multi = plainClip("one", now - 2000)
        multi.addItem(ClipData.Item("two"))
        f.source.desc = multi.description; f.source.clip = multi; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertTrue(f.history.isEmpty())

        // URI-only item rejected without coerceToText.
        val uriClip = ClipData.newRawUri("uri", Uri.parse("content://example/secret"))
        setTimestamp(uriClip.description, now - 2500)
        f.source.desc = uriClip.description; f.source.clip = uriClip; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertTrue(f.history.isEmpty())

        // Intent item rejected.
        val intentClip = ClipData.newIntent("intent", Intent("android.intent.action.VIEW"))
        setTimestamp(intentClip.description, now - 2600)
        f.source.desc = intentClip.description; f.source.clip = intentClip; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)

        // Text plus URI in the same item is ambiguous: rejected.
        val d = ClipDescription("mixed", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)).also { setTimestamp(it, now - 2700) }
        val mixed = ClipData(d, ClipData.Item("text", null, null, Uri.parse("content://example/x")))
        f.source.desc = mixed.description; f.source.clip = mixed; f.source.fire()
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertTrue(f.history.isEmpty())
    }

    @Test fun codeLikeIsNeverHistoryOrPreviewAndUsesUnicodePolicy() {
        val f = fixture()
        val codes = listOf("482913", "1234", "0000", "123 456", "123\u00A0456", "123\u202F456", "123-456", "١٢٣٤٥٦")
        codes.forEachIndexed { index, code ->
            val ts = now - 1_000L - index * 100L
            ordinary(f, code, ts = ts)
            val offer = f.helper.snapshot() as ClipState.Offer
            assertEquals("code $code", ClipKind.CODE, offer.kind)
            assertEquals("fresh copy classified for $code", ts, offer.identity.timestampMs)
            assertNull("code has no preview", offer.preview)
        }
        assertTrue("no code saved to history", f.history.isEmpty())

        val trueCodes = listOf("1234", "12345678", "0000", "123 456", "1234 5678", "1234-5678", "123\u00A0456", "123\u202F456",
            "123-456", "٠١٢٣٤٥", "١٢٣-٤٥٦", " 482913 ")
        for (c in trueCodes) assertTrue("expected code-like: $c", ClipboardManagerHelper.isCodeLike(ClipboardManagerHelper.trimUnicode(c)))
        val notCodes = listOf("123", "123456789", "123  456", "123- 456", "123-456-789", "123_456",
            "+123456", "call 123456", "12345 678", "abc1234", "12", "1234a", "١٢٣", "١٢٣٤٥٦٧٨٩")
        for (c in notCodes) assertFalse("not code-like: $c", ClipboardManagerHelper.isCodeLike(ClipboardManagerHelper.trimUnicode(c)))
    }

    @Test fun previewSanitizesControlsBidiWhitespaceAndCapsAt160CodePoints() {
        val raw = "  hello\n\t\u0007\u202Eworld  \u200Bjoin\u2066"
        val clean = ClipboardManagerHelper.sanitizePreview(raw)
        assertEquals("hello world join", clean)
        val long = "😀".repeat(200)
        val preview = ClipboardManagerHelper.sanitizePreview(long)
        assertEquals(160, preview.codePointCount(0, preview.length))
        val f = fixture()
        val c = plainClip("\n\tLine one\r\nLine two  ", now - 1000)
        f.source.desc = c.description; f.source.clip = c; f.source.fire()
        val offer = f.helper.snapshot() as ClipState.Offer
        assertEquals("Line one Line two", offer.preview)
        assertEquals("history stores exact raw text", listOf("\n\tLine one\r\nLine two  "), f.history)
    }

    @Test fun deadlineIsPerCopyMonotonicAndNeverExtendedOnRefreshOrContextChange() {
        val f = fixture()
        elapsedVar = 10_000L
        val ts = now - 5_000L
        ordinary(f, "monotonic", ts = ts)
        val offer = f.helper.snapshot() as ClipState.Offer
        assertEquals(elapsedVar + (120_000L - 5_000L), offer.deadlineElapsedMs)
        elapsedVar += 50_000L
        f.helper.refresh(); f.helper.onContextChanged()
        assertEquals(offer.deadlineElapsedMs, (f.helper.snapshot() as ClipState.Offer).deadlineElapsedMs)
        elapsedVar += 65_001L
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertTrue(f.helper.stateForTest() is ClipState.None)
    }

    @Test fun enteringMaskRedactsPreviewWritesMarkerAndLeavingMaskDoesNotRestorePreview() {
        val f = fixture()
        val ts = now - 2_000L
        ordinary(f, "ordinary preview text", ts = ts)
        assertNotNull((f.helper.snapshot() as ClipState.Offer).preview)
        f.masked = true
        f.helper.onContextChanged()
        val red = f.helper.snapshot() as ClipState.Offer
        assertEquals(ClipKind.REDACTED, red.kind)
        assertNull(red.preview)
        assertEquals(ts, marker.read())
        // Leave mask in a later field: same copy stays redacted, no preview, no payload read.
        val reads = f.helper.payloadReads
        f.masked = false
        f.helper.onContextChanged()
        val after = f.helper.snapshot() as ClipState.Offer
        assertEquals(ClipKind.REDACTED, after.kind)
        assertNull(after.preview)
        assertEquals(reads, f.helper.payloadReads)
        assertEquals(1, f.history.size)
    }

    @Test fun simulatedRestartWithMarkerFailsClosedForSameTimestampAndRecoversOnNewCopy() {
        val f = fixture()
        val privateTs = now - 1_000L
        f.masked = true
        ordinary(f, "private-across-restart", ts = privateTs)
        assertEquals(0, f.source.clipCalls)
        assertEquals(privateTs, marker.read())
        // New helper instance + new source (process restart); marker persists in noBackupFilesDir.
        val source2 = FakeSource()
        val history2 = ArrayList<String>()
        elapsedVar = 5000L
        val h2 = ClipboardManagerHelper(ctx, source2, marker = marker, clock = { now }, elapsed = { elapsedVar }, addClip = { history2 += it })
        var masked2 = false
        h2.isMasked = { masked2 }; h2.suggestionsEnabled = { true }; h2.historyEnabled = { true }
        h2.markContextKnown(); h2.startListening()
        // Pre-existing copy is not read.
        val same = plainClip("private-across-restart", privateTs)
        source2.desc = same.description; source2.clip = same
        assertTrue(h2.snapshot() is ClipState.None)
        // Repeated event for the same timestamp sees the marker: no payload, no history, redacted only.
        source2.fire()
        assertEquals(0, source2.clipCalls)
        assertEquals(0, h2.payloadReads)
        assertEquals(ClipKind.REDACTED, (h2.snapshot() as ClipState.Offer).kind)
        assertTrue(history2.isEmpty())
        // A new copy with a new timestamp recovers normal observation.
        val freshTs = now - 500L
        val fresh = plainClip("fresh ordinary", freshTs)
        source2.desc = fresh.description; source2.clip = fresh
        source2.fire()
        assertEquals(1, h2.payloadReads)
        assertEquals("fresh ordinary", (h2.snapshot() as ClipState.Offer).preview)
        assertEquals(listOf("fresh ordinary"), history2)
        assertEquals("marker still stores only the private timestamp", privateTs.toString(), marker.pathForTest().readText())
    }

    @Test fun maskedWithAutoSuggestOffSavesNothingAndShowsNothing() {
        val f = fixture(masked = true, suggest = false, historyOn = true)
        ordinary(f, "private with suggest off", ts = now - 1_000)
        assertTrue(f.helper.snapshot() is ClipState.None)
        assertEquals(0, f.source.clipCalls)
        assertTrue(f.history.isEmpty())
        // Turning auto-suggest on later within the window may offer only redacted, still no history.
        f.suggest = true
        f.helper.refresh()
        val offer = f.helper.snapshot() as? ClipState.Offer
        assertTrue(offer == null || offer.kind == ClipKind.REDACTED)
        assertTrue(f.history.isEmpty())
    }

    @Test fun digestConsumptionMatchesFullTextAndTailAndFreshRecopyIsNewIdentity() {
        val f = fixture()
        val longText = "A".repeat(80) + " tail-value-123"
        ordinary(f, longText, ts = now - 1_000)
        val id1 = (f.helper.snapshot() as ClipState.Offer).identity
        assertFalse("wrong text does not consume", f.helper.consumeIfTextMatches("something else"))
        assertTrue(f.helper.snapshot() is ClipState.Offer)
        assertFalse("wrong tail does not consume", f.helper.consumeIfTailMatches("not the tail"))
        assertTrue(f.helper.snapshot() is ClipState.Offer)
        assertTrue("matching tail consumes", f.helper.consumeIfTailMatches("prefix text " + longText.takeLast(64)))
        assertTrue(f.helper.snapshot() is ClipState.None)

        // Fresh copy of identical text has a new identity and is offered again.
        ordinary(f, longText, ts = now - 500)
        val offer2 = f.helper.snapshot() as ClipState.Offer
        assertTrue(offer2.identity != id1)
        assertTrue(f.helper.consumeIfTextMatches(longText))
        assertTrue(f.helper.snapshot() is ClipState.None)
    }

    @Test fun metadataMatchesRevalidationAbortsOnTimestampMaskFlagChanges() {
        val f = fixture()
        ordinary(f, "revalidate me", ts = now - 1000)
        val id = (f.helper.snapshot() as ClipState.Offer).identity
        f.helper.resetCountersForTest()
        assertTrue(f.helper.metadataMatches(id, ClipKind.ORDINARY))
        assertEquals(0, f.helper.payloadReads)
        // Clipboard changed: timestamp mismatch.
        f.source.desc = plainClip("other", now - 900).description
        assertFalse(f.helper.metadataMatches(id, ClipKind.ORDINARY))
        // Masked context: ordinary invalid, redacted valid.
        f.masked = true
        f.source.desc = plainClip("revalidate me", now - 1000).description
        assertFalse(f.helper.metadataMatches(id, ClipKind.ORDINARY))
        assertTrue(f.helper.metadataMatches(id, ClipKind.REDACTED))
        // Sensitive flag makes ordinary/code invalid and redacted valid.
        f.masked = false
        f.source.desc = plainClip("revalidate me", now - 1000, sensitive = true).description
        assertFalse(f.helper.metadataMatches(id, ClipKind.CODE))
        assertTrue(f.helper.metadataMatches(id, ClipKind.REDACTED))
    }

    @Test fun copyContextProtectionMasksNewCopiesWithoutDowngradingRetryableCodeOffer() {
        val f = fixture()
        val codeTs = now - 1_000L
        ordinary(f, "482913", ts = codeTs)
        val codeOffer = f.helper.snapshot() as ClipState.Offer
        assertEquals(ClipKind.CODE, codeOffer.kind)
        // Simulate post-secret protection for new copies while the field privacy mask is false.
        f.copyProtected = true
        // Existing code offer remains retryable through the field privacy gate.
        f.helper.resetCountersForTest()
        assertTrue(f.helper.metadataMatches(codeOffer.identity, ClipKind.CODE))
        assertEquals("482913", f.helper.readVerifiedPayload(codeOffer.identity, ClipKind.CODE))
        assertEquals(1, f.helper.payloadReads)
        // A new copy in the post-secret field is masked before any payload read.
        val readsBefore = f.helper.payloadReads
        ordinary(f, "new secret after code paste", ts = now - 500L)
        assertEquals(readsBefore, f.helper.payloadReads)
        val redacted = f.helper.snapshot() as ClipState.Offer
        assertEquals(ClipKind.REDACTED, redacted.kind)
        assertNull(redacted.preview)
        assertEquals(now - 500L, redacted.identity.timestampMs)
        assertTrue("no history for post-secret copy", f.history.isEmpty())
        assertEquals(now - 500L, marker.read())
    }

    @Test fun translateCanPasteIsMetadataOnlyAndExplicitReadRefusesPrivateOrTooLarge() {
        // Pre-start / unobserved clipboard is refused before any payload read.
        val pre = fixture()
        val preClip = plainClip("pre-start text", now - 1000)
        pre.source.desc = preClip.description; pre.source.clip = preClip
        assertFalse(pre.helper.canPasteForTranslate())
        assertNull(pre.helper.readForTranslate(5000))
        assertEquals(0, pre.source.clipCalls)
        assertEquals(0, pre.helper.payloadReads)

        // Observed ordinary copy: canPaste is metadata-only, explicit read uses the verified read once.
        val f = fixture()
        ordinary(f, "translate text", ts = now - 1_000L)
        val ordinaryIdentity = (f.helper.snapshot() as ClipState.Offer).identity
        f.helper.resetCountersForTest()
        f.source.clipCalls = 0
        assertTrue(f.helper.canPasteForTranslate())
        assertEquals("metadata-only canPaste never reads payload", 0, f.source.clipCalls)
        assertEquals("translate text", f.helper.readForTranslate(5000))
        assertEquals(1, f.source.clipCalls)
        assertEquals(1, f.helper.payloadReads)
        // A second explicit check still requires the same observed identity metadata.
        f.source.desc = plainClip("other", now - 900).description
        assertFalse(f.helper.canPasteForTranslate())
        assertNull(f.helper.readForTranslate(5000))

        // Code-like observed copy: refused by the ordinary-clip Translate policy.
        val code = fixture()
        ordinary(code, "482913", ts = now - 1_000L)
        code.helper.resetCountersForTest()
        code.source.clipCalls = 0
        assertFalse(code.helper.canPasteForTranslate())
        assertNull(code.helper.readForTranslate(5000))
        assertEquals(0, code.source.clipCalls)

        // Too large for Translate is refused by explicit read.
        val big = fixture()
        big.source.desc = plainClip("x".repeat(6000), now - 1_000L).description
        val bigClip = plainClip("x".repeat(6000), now - 1_000L)
        big.source.desc = bigClip.description; big.source.clip = bigClip
        big.source.fire()
        assertTrue(big.helper.canPasteForTranslate())
        assertNull(big.helper.readForTranslate(5000))

        // Sensitive and masked refused metadata-only; marker-matching refused too.
        val sensitive = fixture()
        val sClip = plainClip("secret", now - 1_000L, sensitive = true)
        sensitive.source.desc = sClip.description; sensitive.source.clip = sClip; sensitive.source.fire()
        sensitive.helper.resetCountersForTest(); sensitive.source.clipCalls = 0
        assertFalse(sensitive.helper.canPasteForTranslate())
        assertNull(sensitive.helper.readForTranslate(5000))
        assertEquals(0, sensitive.source.clipCalls)

        val masked = fixture()
        ordinary(masked, "masked text", ts = now - 1_000L)
        masked.masked = true
        masked.helper.onContextChanged()
        masked.helper.resetCountersForTest(); masked.source.clipCalls = 0
        assertFalse(masked.helper.canPasteForTranslate())
        assertNull(masked.helper.readForTranslate(5000))
        assertEquals(0, masked.source.clipCalls)

        val markerF = fixture()
        val markerTs = now - 1_000L
        ordinary(markerF, "marker text", ts = markerTs)
        marker.write(markerTs)
        markerF.helper.resetCountersForTest(); markerF.source.clipCalls = 0
        assertFalse(markerF.helper.canPasteForTranslate())
        assertNull(markerF.helper.readForTranslate(5000))
        assertEquals(0, markerF.source.clipCalls)
        assertTrue(ordinaryIdentity.generation >= 0)
    }
}
