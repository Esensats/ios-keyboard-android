package org.iosclone.keyboard.view

import org.iosclone.keyboard.clipboard.ClipKind
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Visual/measurement constants shared by the strip, inline bar and paste pill. */
object StripGeometry {
    const val STRIP_HEIGHT_DP = 46
    const val CHIP_HEIGHT_DP = 36
    const val CHIP_GUTTER_DP = 5
    const val CHIP_GAP_DP = 6
    const val CHIP_RADIUS_DP = 18
    const val OUTER_PAD_DP = 6
    const val ORB_WIDTH_DP = 44
    const val CLIPBOARD_WIDTH_DP = 44
    const val TOOLS_WIDTH_DP = 36
    const val EYE_WIDTH_DP = 28
    const val PASTE_PAD_DP = 12
    const val PASTE_ICON_DP = 16
    const val PASTE_ICON_GAP_DP = 6
    const val PASTE_ICON_WIDTH_DP = 48
    const val MIN_PROVIDER_VIEWPORT_DP = 96
    const val MAX_CHIP_WIDTH_DP = 280
    const val MIN_CHIP_WIDTH_DP = 48
    const val MAX_SUGGESTIONS = 5
    const val RENDERED_SUGGESTION_CAP = 8
    const val RESPONSE_TIMEOUT_MS = 600L

    fun px(dp: Float, density: Float): Int = (dp * density).roundToInt()
}

enum class PasteChipMode { PREVIEW, FULL_LABEL, SHORT_LABEL, ICON }

data class ProviderChipMetric(val widthPx: Int, val pinned: Boolean)

data class StripLayoutInput(
    val widthPx: Int,
    val density: Float,
    val rtl: Boolean,
    val configuredOrb: Boolean,
    val configuredClipboard: Boolean,
    val configuredTools: Boolean,
    val incognito: Boolean,
    val chips: List<ProviderChipMetric>,
    val inlinePending: Boolean,
    val reserveProviderPx: Int,
    val pasteKind: ClipKind?,
    val pasteNaturalWidths: Map<PasteChipMode, Int>
)

enum class InlineLayoutMode { NONE, SINGLE_CENTER, SCROLL_ALL, PINNED_TRAILING }

data class StripLayoutResult(
    val showOrb: Boolean,
    val showClipboard: Boolean,
    val showTools: Boolean,
    val showIncognito: Boolean,
    val contentLeftPx: Int,
    val contentRightPx: Int,
    val pasteMode: PasteChipMode?,
    val pasteLeftPx: Int,
    val pasteWidthPx: Int,
    val inlineActive: Boolean,
    val inlineMode: InlineLayoutMode,
    val scrollIndices: List<Int>,
    val pinnedIndices: List<Int>,
    val scrollLaneLeftPx: Int,
    val scrollLaneRightPx: Int,
    val scrollContentViewWidthPx: Int,
    val centerSingle: Boolean,
    val pinnedLeftPx: Int,
    val pinnedWidthPx: Int
)

/**
 * Pure measured strip layout: preserves the incognito eye and configured controls
 * wherever possible, degrades the paste pill (preview -> label -> icon), keeps one
 * provider scroll lane, and pins a trailing action only when it and a meaningful
 * account viewport fit (otherwise everything stays in provider order in one lane).
 */
object StripLayout {
    fun compute(input: StripLayoutInput): StripLayoutResult {
        val d = input.density
        val w = input.widthPx.coerceAtLeast(0)
        val pad = StripGeometry.px(StripGeometry.OUTER_PAD_DP.toFloat(), d)
        val orbW = StripGeometry.px(StripGeometry.ORB_WIDTH_DP.toFloat(), d)
        val clipW = StripGeometry.px(StripGeometry.CLIPBOARD_WIDTH_DP.toFloat(), d)
        val toolsW = StripGeometry.px(StripGeometry.TOOLS_WIDTH_DP.toFloat(), d)
        val eyeW = StripGeometry.px(StripGeometry.EYE_WIDTH_DP.toFloat(), d)
        val gap = StripGeometry.px(StripGeometry.CHIP_GAP_DP.toFloat(), d)
        val minProviderDefault = StripGeometry.px(StripGeometry.MIN_PROVIDER_VIEWPORT_DP.toFloat(), d)
        val iconW = StripGeometry.px(StripGeometry.PASTE_ICON_WIDTH_DP.toFloat(), d)

        var showOrb = input.configuredOrb
        var showClip = input.configuredClipboard
        var showTools = input.configuredTools
        val showEye = input.incognito
        val inlineActive = input.chips.isNotEmpty() || input.inlinePending

        fun contentLeft(orb: Boolean) = pad + (if (orb) orbW else 0) + (if (showEye) eyeW else 0)
        fun contentRight(clip: Boolean, tools: Boolean) = w - pad - (if (clip) clipW else 0) - (if (tools) toolsW else 0)

        fun firstNonPinnedWidth(): Int? {
            val m = input.chips.firstOrNull { !it.pinned } ?: input.chips.firstOrNull()
            return m?.widthPx
        }

        fun minProviderNeeded(): Int {
            if (!inlineActive) return 0
            return if (input.chips.isEmpty()) input.reserveProviderPx.coerceAtLeast(1)
            else min(minProviderDefault, firstNonPinnedWidth() ?: minProviderDefault).coerceAtLeast(1)
        }

        fun candidateModes(kind: ClipKind): List<PasteChipMode> = when (kind) {
            ClipKind.ORDINARY -> listOf(PasteChipMode.PREVIEW, PasteChipMode.FULL_LABEL, PasteChipMode.ICON)
            ClipKind.CODE -> listOf(PasteChipMode.FULL_LABEL, PasteChipMode.SHORT_LABEL, PasteChipMode.ICON)
            ClipKind.REDACTED -> listOf(PasteChipMode.FULL_LABEL, PasteChipMode.ICON)
        }

        data class Fit(val mode: PasteChipMode?, val pasteWidth: Int, val providerLane: Int,
                       val contentLeft: Int, val contentRight: Int)

        fun tryFit(orb: Boolean, clip: Boolean, tools: Boolean): Fit? {
            val cl = contentLeft(orb)
            val cr = contentRight(clip, tools)
            val avail = cr - cl
            if (avail <= 0) return null
            val kind = input.pasteKind
            if (kind == null) {
                return Fit(null, 0, if (inlineActive) avail else 0, cl, cr)
            }
            val minProv = minProviderNeeded()
            for (mode in candidateModes(kind)) {
                val natural = input.pasteNaturalWidths[mode] ?: continue
                var modeWidth = natural
                if (mode == PasteChipMode.PREVIEW && !inlineActive) {
                    // Ordinary strip: a long ordinary preview is clamped to the content area.
                    modeWidth = min(natural, avail)
                    if (modeWidth <= 0) continue
                    return Fit(mode, modeWidth, 0, cl, cr)
                }
                if (mode == PasteChipMode.ICON && !inlineActive) {
                    modeWidth = min(natural, avail)
                    if (modeWidth <= 0) continue
                    return Fit(mode, modeWidth, 0, cl, cr)
                }
                val needed = if (inlineActive) modeWidth + gap + minProv else modeWidth
                if (needed > avail) continue
                val providerLane = if (inlineActive) avail - modeWidth - gap else 0
                return Fit(mode, modeWidth, providerLane, cl, cr)
            }
            return null
        }

        var fit: Fit? = null
        while (fit == null) {
            fit = tryFit(showOrb, showClip, showTools)
            if (fit != null) break
            when {
                showTools -> showTools = false
                showOrb -> showOrb = false
                showClip -> showClip = false
                else -> {
                    // Absolute floor: tiny width uses all remaining space for the minimum
                    // paste icon and a possible clipped provider lane.
                    val cl = contentLeft(showOrb)
                    val cr = contentRight(showClip, showTools)
                    val avail = max(0, cr - cl)
                    val kind = input.pasteKind
                    if (kind != null) {
                        val minIcon = if (inlineActive) min(iconW, max(0, avail - gap - minProviderNeeded())) else iconW
                        val pw = when {
                            avail <= 0 -> 0
                            inlineActive && avail >= iconW + gap + 1 -> iconW
                            inlineActive -> max(0, min(iconW, avail - gap - 1))
                            else -> min(iconW, avail)
                        }
                        val lane = if (inlineActive) max(0, avail - pw - (if (pw > 0) gap else 0)) else 0
                        fit = Fit(PasteChipMode.ICON, pw.coerceAtLeast(0), lane, cl, cr)
                    } else {
                        fit = Fit(null, 0, if (inlineActive) avail else 0, cl, cr)
                    }
                    break
                }
            }
        }
        val f = fit!!

        // Paste placement and provider lane rectangle.
        var pasteLeft = 0
        var pasteWidth = 0
        var pasteMode: PasteChipMode? = f.mode
        var laneLeft = 0
        var laneRight = 0
        if (input.pasteKind != null && f.mode != null) {
            pasteWidth = f.pasteWidth
            if (pasteWidth <= 0) {
                pasteMode = null
            } else if (!inlineActive) {
                val contentW = f.contentRight - f.contentLeft
                pasteLeft = f.contentLeft + (contentW - pasteWidth) / 2
            } else if (input.rtl) {
                pasteLeft = f.contentRight - pasteWidth
            } else {
                pasteLeft = f.contentLeft
            }
        }
        if (inlineActive) {
            if (input.pasteKind != null && pasteMode != null) {
                if (input.rtl) {
                    laneLeft = f.contentLeft
                    laneRight = f.contentRight - pasteWidth - gap
                } else {
                    laneLeft = f.contentLeft + pasteWidth + gap
                    laneRight = f.contentRight
                }
            } else {
                laneLeft = f.contentLeft
                laneRight = f.contentRight
            }
            if (laneRight < laneLeft) laneRight = laneLeft
        }

        val chips = input.chips
        var inlineMode = InlineLayoutMode.NONE
        var scrollIndices: List<Int> = emptyList()
        var pinnedIndices: List<Int> = emptyList()
        var scrollLaneLeft = laneLeft
        var scrollLaneRight = laneRight
        var scrollContentWidth = laneRight - laneLeft
        var centerSingle = false
        var pinnedLeft = 0
        var pinnedWidth = 0

        if (inlineActive && chips.isNotEmpty()) {
            val laneWidth = laneRight - laneLeft
            val widths = chips.map { it.widthPx }
            val nonPinned = chips.indices.filter { !chips[it].pinned }
            val pinned = chips.indices.filter { chips[it].pinned }
            val allIndices = chips.indices.toList()
            val totalNatural = widths.sum() + gap * (chips.size - 1).coerceAtLeast(0)
            if (chips.size == 1) {
                val cw = widths[0]
                if (cw <= laneWidth) {
                    inlineMode = InlineLayoutMode.SINGLE_CENTER
                    centerSingle = true
                    scrollIndices = listOf(0)
                    scrollContentWidth = laneWidth
                } else {
                    inlineMode = InlineLayoutMode.SCROLL_ALL
                    scrollIndices = listOf(0)
                    scrollContentWidth = cw
                }
            } else if (nonPinned.isNotEmpty() && pinned.isNotEmpty()) {
                val pinnedNatural = pinned.sumOf { widths[it] } + gap * (pinned.size - 1)
                val firstNon = widths[nonPinned.first()]
                val minViewport = min(minProviderDefault, firstNon)
                if (pinnedNatural + gap + minViewport <= laneWidth) {
                    inlineMode = InlineLayoutMode.PINNED_TRAILING
                    scrollIndices = nonPinned
                    pinnedIndices = pinned
                    pinnedWidth = pinnedNatural
                    val nonWidth = laneWidth - gap - pinnedNatural
                    if (input.rtl) {
                        pinnedLeft = laneLeft
                        scrollLaneLeft = laneLeft + pinnedNatural + gap
                        scrollLaneRight = laneRight
                    } else {
                        pinnedLeft = laneRight - pinnedNatural
                        scrollLaneLeft = laneLeft
                        scrollLaneRight = laneLeft + nonWidth
                    }
                    val nonNatural = nonPinned.sumOf { widths[it] } + gap * (nonPinned.size - 1)
                    scrollContentWidth = max(nonNatural, nonWidth)
                } else {
                    inlineMode = InlineLayoutMode.SCROLL_ALL
                    scrollIndices = allIndices
                    scrollContentWidth = max(totalNatural, laneWidth)
                }
            } else {
                // All non-pinned, or all pinned: one scroll lane in provider order. A full
                // row starts at the logical start; overflow is clipped and scrollable.
                inlineMode = InlineLayoutMode.SCROLL_ALL
                scrollIndices = allIndices
                scrollContentWidth = max(totalNatural, laneWidth)
            }
        }

        return StripLayoutResult(
            showOrb = showOrb,
            showClipboard = showClip,
            showTools = showTools,
            showIncognito = showEye,
            contentLeftPx = f.contentLeft,
            contentRightPx = f.contentRight,
            pasteMode = pasteMode,
            pasteLeftPx = pasteLeft,
            pasteWidthPx = pasteWidth,
            inlineActive = inlineActive,
            inlineMode = inlineMode,
            scrollIndices = scrollIndices,
            pinnedIndices = pinnedIndices,
            scrollLaneLeftPx = scrollLaneLeft,
            scrollLaneRightPx = scrollLaneRight,
            scrollContentViewWidthPx = scrollContentWidth,
            centerSingle = centerSingle,
            pinnedLeftPx = pinnedLeft,
            pinnedWidthPx = pinnedWidth
        )
    }
}
