package org.iosclone.keyboard

import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.view.InlineLayoutMode
import org.iosclone.keyboard.view.PasteChipMode
import org.iosclone.keyboard.view.ProviderChipMetric
import org.iosclone.keyboard.view.StripGeometry
import org.iosclone.keyboard.view.StripLayout
import org.iosclone.keyboard.view.StripLayoutInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure measured strip layout: responsive paste degradation, one scroll lane, pin exception. */
class StripLayoutTest {
    private val d = 3f
    private fun px(dp: Int) = (dp * d).toInt()

    private fun input(
        widthDp: Int,
        chips: List<ProviderChipMetric> = emptyList(),
        pending: Boolean = false,
        kind: ClipKind? = null,
        widths: Map<PasteChipMode, Int> = emptyMap(),
        orb: Boolean = true,
        clip: Boolean = true,
        tools: Boolean = false,
        eye: Boolean = false,
        rtl: Boolean = false
    ) = StripLayoutInput(
        widthPx = px(widthDp), density = d, rtl = rtl,
        configuredOrb = orb, configuredClipboard = clip, configuredTools = tools, incognito = eye,
        chips = chips, inlinePending = pending, reserveProviderPx = px(96),
        pasteKind = kind, pasteNaturalWidths = widths
    )

    private fun pasteWidths(preview: Int, full: Int, short: Int = full, icon: Int = px(48)) =
        mapOf(PasteChipMode.PREVIEW to preview, PasteChipMode.FULL_LABEL to full,
            PasteChipMode.SHORT_LABEL to short, PasteChipMode.ICON to icon)

    @Test fun keepsAccessoriesAndFitsPasteAndProviderAt320() {
        val r = StripLayout.compute(input(320, chips = listOf(ProviderChipMetric(px(150), false)),
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(110), px(90))))
        assertTrue(r.showOrb && r.showClipboard && !r.showTools)
        assertEquals(PasteChipMode.PREVIEW, r.pasteMode)
        assertEquals(px(110), r.pasteWidthPx)
        assertEquals(px(6) + px(44), r.contentLeftPx) // outer pad + orb
        assertTrue(r.inlineActive)
        assertTrue(r.scrollLaneRightPx - r.scrollLaneLeftPx >= px(96))
    }

    @Test fun ordinaryLongPreviewDropsToPasteLabelInsteadOfClampingOrEllipsizing() {
        // 320dp with orb + clipboard: content = 220dp. Preview 300dp does not fit; drop preview
        // to the complete localized Paste label instead of clamping/ellipsizing it.
        val label = StripLayout.compute(input(320, chips = emptyList(),
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(300), px(90), px(90), px(48))))
        assertEquals(PasteChipMode.FULL_LABEL, label.pasteMode)
        assertEquals(px(90), label.pasteWidthPx)
        assertTrue("label fits completely", label.pasteWidthPx <= label.contentRightPx - label.contentLeftPx)
        // If that label also does not fit, degrade again to the complete icon pill.
        val icon = StripLayout.compute(input(320, chips = emptyList(),
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(300), px(260), px(120), px(48))))
        assertEquals(PasteChipMode.ICON, icon.pasteMode)
        assertEquals(px(48), icon.pasteWidthPx)
        // A short preview that does fit still uses the full preview pill.
        val short = StripLayout.compute(input(320, chips = emptyList(),
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(160), px(90), px(90), px(48))))
        assertEquals(PasteChipMode.PREVIEW, short.pasteMode)
        assertEquals(px(160), short.pasteWidthPx)
    }

    @Test fun progressiveDegradationWithProvider() {
        val w = pasteWidths(preview = px(300), full = px(200), short = px(120), icon = px(48))
        val r = StripLayout.compute(input(393, chips = listOf(ProviderChipMetric(px(180), false)),
            kind = ClipKind.ORDINARY, widths = w, tools = false))
        // content ~ 229dp; preview 300 > 229 -> label 200 requires +6+96=302 >229 -> icon 48 fits.
        assertEquals(PasteChipMode.ICON, r.pasteMode)
        assertEquals(px(48), r.pasteWidthPx)
        assertTrue(r.showOrb && r.showClipboard)
    }

    @Test fun codeAndRedactedModesHaveNoPreviewStage() {
        val w = pasteWidths(px(40), px(120), px(70), px(48))
        val code = StripLayout.compute(input(393, chips = listOf(ProviderChipMetric(px(180), false)),
            kind = ClipKind.CODE, widths = w))
        assertEquals(PasteChipMode.FULL_LABEL, code.pasteMode) // "Paste code" fits
        val wideCode = StripLayout.compute(input(320, chips = listOf(ProviderChipMetric(px(120), false)),
            kind = ClipKind.CODE, widths = pasteWidths(px(40), px(220), px(70), px(48))))
        assertEquals(PasteChipMode.SHORT_LABEL, wideCode.pasteMode) // degraded to "Paste"
        val red = StripLayout.compute(input(320, chips = listOf(ProviderChipMetric(px(120), false)),
            kind = ClipKind.REDACTED, widths = pasteWidths(px(40), px(220), px(70), px(48))))
        assertEquals(PasteChipMode.ICON, red.pasteMode)
    }

    @Test fun hidesConfiguredAccessoriesInOrderToolsOrbClipboardButKeepsEye() {
        // Wide paste + provider forces every degradation then accessory hiding; eye stays.
        val w = pasteWidths(px(300), px(240), px(160), px(48))
        var chips = listOf(ProviderChipMetric(px(120), false))
        // Start: all controls + eye => content narrow. ICON needs 48+6+96=150dp.
        val r = StripLayout.compute(input(360, chips = chips, kind = ClipKind.ORDINARY, widths = w,
            orb = true, clip = true, tools = true, eye = true))
        assertTrue("eye never hidden", r.showIncognito)
        // 360 - 12 - eye 28 - 44 - 44 - 36 = 196dp, icon fits with all controls, so nothing hidden yet.
        assertTrue(r.showTools && r.showOrb && r.showClipboard)
        // Make content too narrow for even icon+provider: width 300 with all controls => 136dp avail < 150.
        val narrow = StripLayout.compute(input(300, chips = chips, kind = ClipKind.ORDINARY, widths = w,
            orb = true, clip = true, tools = true, eye = true))
        assertTrue(narrow.showIncognito)
        assertFalse("tools hidden first", narrow.showTools)
        assertTrue(narrow.showOrb)
        // Even narrower: orb then clipboard hidden in order.
        val narrower = StripLayout.compute(input(250, chips = chips, kind = ClipKind.ORDINARY, widths = w,
            orb = true, clip = true, tools = true, eye = true))
        assertTrue(narrower.showIncognito)
        assertFalse(narrower.showTools)
        assertFalse(narrower.showOrb)
    }

    @Test fun singleSuggestionCenteredAndWideSuggestionScrolls() {
        val centered = StripLayout.compute(input(393, chips = listOf(ProviderChipMetric(px(170), false))))
        assertEquals(InlineLayoutMode.SINGLE_CENTER, centered.inlineMode)
        assertTrue(centered.centerSingle)
        assertEquals(listOf(0), centered.scrollIndices)
        assertEquals(centered.scrollLaneRightPx - centered.scrollLaneLeftPx, centered.scrollContentViewWidthPx)
        val wide = StripLayout.compute(input(320, chips = listOf(ProviderChipMetric(px(280), false))))
        assertEquals(InlineLayoutMode.SCROLL_ALL, wide.inlineMode)
        assertFalse(wide.centerSingle)
        assertEquals(px(280), wide.scrollContentViewWidthPx)
    }

    @Test fun multipleSuggestionsStartAtLogicalStartWithNoTrailingGap() {
        val chips = listOf(ProviderChipMetric(px(150), false), ProviderChipMetric(px(150), false), ProviderChipMetric(px(150), false))
        val ltr = StripLayout.compute(input(393, chips = chips, orb = false, clip = false))
        assertEquals(InlineLayoutMode.SCROLL_ALL, ltr.inlineMode)
        assertEquals(listOf(0, 1, 2), ltr.scrollIndices)
        val natural = px(450) + px(6) * 2
        assertTrue(ltr.scrollContentViewWidthPx >= natural)
        assertFalse(ltr.centerSingle)
        val rtl = StripLayout.compute(input(393, chips = chips, orb = false, clip = false, rtl = true))
        assertEquals(InlineLayoutMode.SCROLL_ALL, rtl.inlineMode)
        assertTrue("RTL content width covers scroll range", rtl.scrollContentViewWidthPx >= natural)
    }

    @Test fun pinnedTrailingOnlyWhenCompleteActionAndAccountViewportFit() {
        val chips = listOf(ProviderChipMetric(px(170), false), ProviderChipMetric(px(96), true))
        val fits = StripLayout.compute(input(393, chips = chips, orb = false, clip = false))
        assertEquals(InlineLayoutMode.PINNED_TRAILING, fits.inlineMode)
        assertEquals(listOf(0), fits.scrollIndices)
        assertEquals(listOf(1), fits.pinnedIndices)
        assertEquals(px(96), fits.pinnedWidthPx)
        // LTR: pinned fixed at trailing (right) edge of provider lane
        assertEquals(fits.scrollLaneRightPx + px(6), fits.pinnedLeftPx)
        // RTL: pinned fixed at trailing (left) edge
        val rtl = StripLayout.compute(input(393, chips = chips, orb = false, clip = false, rtl = true))
        assertEquals(InlineLayoutMode.PINNED_TRAILING, rtl.inlineMode)
        assertEquals(rtl.contentLeftPx, rtl.pinnedLeftPx)
        assertEquals(rtl.pinnedLeftPx + rtl.pinnedWidthPx + px(6), rtl.scrollLaneLeftPx)
        // Too wide for meaningful account viewport: all suggestions scroll in provider order.
        val tooWide = listOf(ProviderChipMetric(px(80), false), ProviderChipMetric(px(180), true))
        val fallback = StripLayout.compute(input(240, chips = tooWide, orb = false, clip = false))
        assertEquals(InlineLayoutMode.SCROLL_ALL, fallback.inlineMode)
        assertEquals(listOf(0, 1), fallback.scrollIndices)
        assertTrue(fallback.pinnedIndices.isEmpty())
    }

    @Test fun allPinnedOrMultiplePinnedStayInOneProviderOrderLane() {
        val chips = listOf(ProviderChipMetric(px(110), true), ProviderChipMetric(px(110), true))
        val r = StripLayout.compute(input(393, chips = chips, orb = false, clip = false))
        assertEquals(InlineLayoutMode.SCROLL_ALL, r.inlineMode)
        assertEquals(listOf(0, 1), r.scrollIndices)
        assertTrue(r.pinnedIndices.isEmpty())
    }

    @Test fun rtlPlacesPasteAtLogicalStartAndProviderLaneToItsLeft() {
        val r = StripLayout.compute(input(393, chips = listOf(ProviderChipMetric(px(150), false)),
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(120), px(80)), rtl = true))
        assertEquals(PasteChipMode.PREVIEW, r.pasteMode)
        assertEquals(r.contentRightPx - r.pasteWidthPx, r.pasteLeftPx)
        assertEquals(r.contentLeftPx, r.scrollLaneLeftPx)
        assertEquals(r.pasteLeftPx - px(6), r.scrollLaneRightPx)
    }

    @Test fun pendingProviderReservesLaneBeforeChipsArrive() {
        val r = StripLayout.compute(input(360, chips = emptyList(), pending = true,
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(120), px(80))))
        assertTrue(r.inlineActive)
        assertEquals(InlineLayoutMode.NONE, r.inlineMode)
        assertTrue(r.scrollLaneRightPx - r.scrollLaneLeftPx >= px(96))
        assertEquals(PasteChipMode.PREVIEW, r.pasteMode)
    }

    @Test fun tinyWidthUsesMinimumPasteAndRemainingLaneWithoutCrash() {
        val r = StripLayout.compute(input(80, chips = listOf(ProviderChipMetric(px(60), false)),
            kind = ClipKind.ORDINARY, widths = pasteWidths(px(80), px(60), px(40), px(48)),
            orb = true, clip = true, tools = true, eye = true))
        assertTrue(r.showIncognito)
        assertFalse(r.showTools || r.showOrb || r.showClipboard)
        assertTrue(r.pasteWidthPx >= 0)
        assertTrue(r.scrollLaneLeftPx <= r.scrollLaneRightPx)
        val noInline = StripLayout.compute(input(80, kind = ClipKind.REDACTED,
            widths = pasteWidths(0, px(60), px(40), px(48)), orb = true, clip = true, eye = true))
        assertTrue(noInline.pasteWidthPx in 1..px(44))
        assertTrue(noInline.pasteLeftPx >= 0)
    }

    @Test fun longTranslationsStillDegradeToIcon() {
        val longLabel = px(180)
        val r = StripLayout.compute(input(360, chips = listOf(ProviderChipMetric(px(120), false)),
            kind = ClipKind.CODE, widths = pasteWidths(0, longLabel, px(180), px(48))))
        assertEquals(PasteChipMode.ICON, r.pasteMode)
        assertTrue(r.showOrb && r.showClipboard)
    }
}
