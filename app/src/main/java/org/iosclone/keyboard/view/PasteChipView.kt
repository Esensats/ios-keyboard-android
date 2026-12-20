package org.iosclone.keyboard.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import org.iosclone.keyboard.autofill.ChipTokens
import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.i18n.tr
import org.iosclone.keyboard.theme.ThemeColors
import kotlin.math.abs
import kotlin.math.min

/**
 * The single real quick-paste control for all API levels (26+).
 *
 * It is a focusable, clickable host View inside stripHost: a 36dp pill centered in the
 * 46dp row, with the full row height as its hit target, a localized accessible action
 * label (never clipboard text), a host ripple, one haptic on a confirmed click, and
 * horizontal swipe forwarding to the strip's undo/redo handler while inline autofill
 * is inactive.
 */
class PasteChipView(context: Context) : View(context) {

    var onPasteRequested: (() -> Unit)? = null
    var onSwipe: ((Int) -> Unit)? = null
    /** Called on ACTION_DOWN so the service captures the offer/epochs at tap start. */
    var onPressStart: (() -> Unit)? = null

    private var theme: ThemeColors = ThemeColors.Light
    private var styledTheme: ThemeColors? = ThemeColors.Light
    private var tokens: ChipTokens = ChipTokens.forTheme(ThemeColors.Light)
    private var styleRebuilds = 0
    private var backgroundRebuilds = 0
    private var kind: ClipKind? = null
    private var preview: String? = null
    private var hasOffer: Boolean = false
    private var shown: Boolean = false
    private var mode: PasteChipMode = PasteChipMode.FULL_LABEL
    private var rtl: Boolean = false
    private var maxTextWidthPx: Int = Int.MAX_VALUE

    private val d: Float get() = resources.displayMetrics.density
    private val cappedFontScale: Float get() = min(resources.configuration.fontScale, MAX_FONT_SCALE)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private var textSizePx: Float = 0f
    private var swipeDownX = 0f
    private var swipeDownY = 0f
    private var swiped = false
    private var downInside = false
    private var touchSequenceActive = false
    private var pasteIcon: Drawable? = null

    private val touchSlop: Int get() = maxOf((24f * d).toInt(), ViewConfiguration.get(context).scaledTouchSlop)

    init {
        isFocusable = false
        isClickable = false
        isLongClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        visibility = GONE
        setWillNotDraw(false)
        setOnClickListener {
            if (!hasOffer || !shown || !isClickable) return@setOnClickListener
            // Touch sequences already captured their context on ACTION_DOWN. Programmatic,
            // keyboard and TalkBack clicks have no DOWN, so capture here on activation.
            if (!touchSequenceActive) onPressStart?.invoke()
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onPasteRequested?.invoke()
        }
        loadIcon()
        rebuildStyles(rebuildBackground = true)
    }

    private fun loadIcon() {
        val id = resources.getIdentifier("ic_t_paste", "drawable", context.packageName)
        pasteIcon = if (id != 0) ContextCompat.getDrawable(context, id)?.mutate() else null
    }

    private fun fullActionLabel(): String = if (kind == ClipKind.CODE) tr("Paste code") else tr("Paste")

    private fun previewLabel(): String {
        val p = preview ?: return tr("Paste")
        if (p.isEmpty()) return tr("Paste")
        // Isolate the clipboard preview so it cannot reorder the localized action label.
        return tr("Paste") + " \u201C\u2068" + p + "\u2069\u201D"
    }

    private fun labelForMode(m: PasteChipMode): String = when (m) {
        PasteChipMode.PREVIEW -> previewLabel()
        PasteChipMode.FULL_LABEL -> fullActionLabel()
        PasteChipMode.SHORT_LABEL -> tr("Paste")
        PasteChipMode.ICON -> ""
    }

    /** Bind an offer; null clears and hides the view synchronously. Repeated binding of the
     *  same kind/preview is a no-op (sync runs on every keystroke while an offer waits). */
    fun setOffer(kind: ClipKind?, preview: String?) {
        if (kind == null) {
            clearOffer()
            return
        }
        if (hasOffer && this.kind == kind && this.preview == preview) return
        cancelPressed()
        this.kind = kind
        this.preview = preview
        hasOffer = true
        if (shown) contentDescription = fullActionLabel()
        rebuildStyles(rebuildBackground = false)
        setShown(shown || (visibility == VISIBLE))
        invalidate()
    }

    /** Show/hide without unbinding the offer (blockers hide and later restore it). */
    fun setShown(show: Boolean) {
        val next = show && hasOffer
        val nextDesc = if (next) fullActionLabel() else null
        val nextVis = if (next) VISIBLE else GONE
        if (shown == next && visibility == nextVis && isClickable == next && isFocusable == next && contentDescription == nextDesc) return
        shown = next
        if (shown) {
            visibility = VISIBLE
            isClickable = true
            isFocusable = true
            contentDescription = nextDesc
        } else {
            cancelPressed()
            visibility = GONE
            contentDescription = null
            isClickable = false
            isFocusable = false
        }
        invalidate()
    }

    fun clearOffer() = hideChip()

    private fun hideChip() {
        if (!hasOffer && kind == null && preview == null && !shown && visibility == GONE &&
            contentDescription == null && !isClickable && !isFocusable) return
        cancelPressed()
        hasOffer = false
        shown = false
        kind = null
        preview = null
        visibility = GONE
        contentDescription = null
        isClickable = false
        isFocusable = false
        invalidate()
    }

    fun hasOfferForTest(): Boolean = hasOffer && shown
    fun kindForTest(): ClipKind? = kind
    fun previewForTest(): String? = preview
    fun modeForTest(): PasteChipMode = mode
    fun displayedLabelForTest(): String = labelForMode(mode)
    fun styleRebuildCountForTest(): Int = styleRebuilds
    fun backgroundRebuildCountForTest(): Int = backgroundRebuilds

    fun applyTheme(t: ThemeColors) {
        if (styledTheme == t && theme == t) return
        styledTheme = t
        theme = t
        tokens = ChipTokens.forTheme(t)
        rebuildStyles(rebuildBackground = true)
        invalidate()
    }

    fun setRtl(value: Boolean) {
        if (rtl != value) { rtl = value; inspect(); invalidate() }
    }

    fun setDisplayMode(m: PasteChipMode, widthPx: Int, heightPx: Int) {
        val newMax = maxOf(0, widthPx - 2 * StripGeometry.px(StripGeometry.PASTE_PAD_DP.toFloat(), d) - StripGeometry.px(StripGeometry.PASTE_ICON_DP.toFloat(), d) - StripGeometry.px(StripGeometry.PASTE_ICON_GAP_DP.toFloat(), d))
        if (mode == m && maxTextWidthPx == newMax) return
        mode = m
        maxTextWidthPx = newMax
        rebuildStyles(rebuildBackground = false)
        invalidate()
    }

    private fun rebuildStyles(rebuildBackground: Boolean) {
        styleRebuilds++
        // Text size: 14dp equivalent at capped font scale, shrunk to fit the 36dp pill.
        val chipPx = 36f * d
        var px = 14f * d * cappedFontScale
        titlePaint.textSize = px
        titlePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        titlePaint.color = tokens.title
        val fm = titlePaint.fontMetrics
        val maxLine = chipPx - 8f * d
        while (px > 8f * d && (fm.descent - fm.ascent) > maxLine) {
            px -= 0.5f * d
            titlePaint.textSize = px
        }
        textSizePx = px
        pasteIcon?.setTint(tokens.title)
        if (rebuildBackground) rebuildBackground()
    }

    private fun rebuildBackground() {
        backgroundRebuilds++
        val inset = StripGeometry.px(StripGeometry.CHIP_GUTTER_DP.toFloat(), d)
        val pill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = StripGeometry.px(StripGeometry.CHIP_RADIUS_DP.toFloat(), d).toFloat()
            setColor(tokens.fill)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = StripGeometry.px(StripGeometry.CHIP_RADIUS_DP.toFloat(), d).toFloat()
            setColor(0xFFFFFFFF.toInt())
        }
        val ripple = RippleDrawable(ColorStateList.valueOf(theme.selectionFill), pill, mask)
        background = InsetDrawable(ripple, 0, inset, 0, inset)
    }

    private fun textSizeFor(m: PasteChipMode): Float = when (m) {
        PasteChipMode.PREVIEW, PasteChipMode.FULL_LABEL -> min(14f * d * cappedFontScale, maxOf(10f * d, 22f * d))
        PasteChipMode.SHORT_LABEL -> min(14f * d * cappedFontScale, maxOf(10f * d, 22f * d))
        PasteChipMode.ICON -> 0f
    }.let { base ->
        // Keep measured line height under the 36dp chip.
        val probe = TextPaint(titlePaint)
        probe.textSize = base
        val fm = probe.fontMetrics
        if ((fm.descent - fm.ascent) > 28f * d) base * (28f * d / (fm.descent - fm.ascent)) else base
    }

    /** Natural intrinsic widths for layout planning (preview, full label, short label, icon). */
    fun naturalWidths(): Map<PasteChipMode, Int> {
        if (!hasOffer) return emptyMap()
        val pad = StripGeometry.px(StripGeometry.PASTE_PAD_DP.toFloat(), d)
        val icon = StripGeometry.px(StripGeometry.PASTE_ICON_DP.toFloat(), d)
        val gap = StripGeometry.px(StripGeometry.PASTE_ICON_GAP_DP.toFloat(), d)
        val out = HashMap<PasteChipMode, Int>()
        val probe = TextPaint(titlePaint)
        for (m in PasteChipMode.values()) {
            val label = labelForMode(m)
            if (m == PasteChipMode.ICON) {
                out[m] = StripGeometry.px(StripGeometry.PASTE_ICON_WIDTH_DP.toFloat(), d)
            } else {
                probe.textSize = textSizeFor(m)
                var tw = probe.measureText(label).let { if (it.isNaN()) 0f else it }
                if (m == PasteChipMode.PREVIEW) {
                    tw = min(tw, 240f * d)
                }
                out[m] = pad * 2 + icon + gap + tw.toInt()
            }
        }
        return out
    }

    private fun fullLabelForMode(m: PasteChipMode): String = labelForMode(m)

    private fun textPx(m: PasteChipMode): Float = when (m) {
        PasteChipMode.PREVIEW, PasteChipMode.FULL_LABEL -> min(14f * d * cappedFontScale, 22f * d)
        PasteChipMode.SHORT_LABEL -> min(14f * d * cappedFontScale, 22f * d)
        PasteChipMode.ICON -> 0f
    }.let { base ->
        val probe = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = base }
        val fm = probe.fontMetrics
        if ((fm.descent - fm.ascent) > 28f * d) base * (28f * d / (fm.descent - fm.ascent)) else base
    }

    override fun onDraw(canvas: Canvas) {
        if (!hasOffer) return
        val h = height.toFloat()
        val pad = StripGeometry.px(StripGeometry.PASTE_PAD_DP.toFloat(), d).toFloat()
        val iconSize = StripGeometry.px(StripGeometry.PASTE_ICON_DP.toFloat(), d).toFloat()
        val gap = StripGeometry.px(StripGeometry.PASTE_ICON_GAP_DP.toFloat(), d).toFloat()
        val cy = h / 2f
        val iconLeft = if (rtl) width - pad - iconSize else pad
        pasteIcon?.let { ic ->
            val s = iconSize.toInt()
            val cx = (iconLeft + iconSize / 2f).toInt()
            val top = (cy - iconSize / 2f).toInt()
            ic.setBounds(cx - s / 2, top, cx - s / 2 + s, top + s)
            ic.setTint(tokens.title)
            ic.draw(canvas)
        }
        val label = fullLabelForMode(mode)
        if (mode != PasteChipMode.ICON && label.isNotEmpty()) {
            val px = textPx(mode)
            titlePaint.textSize = px
            titlePaint.color = tokens.title
            val avail = maxOf(0f, width - 2 * pad - iconSize - gap)
            val ellipsized = TextUtils.ellipsize(label, titlePaint, avail, TextUtils.TruncateAt.END)
            val fm = titlePaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            if (rtl) {
                titlePaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(ellipsized, 0, ellipsized.length, width - pad - iconSize - gap, baseline, titlePaint)
            } else {
                titlePaint.textAlign = Paint.Align.LEFT
                canvas.drawText(ellipsized, 0, ellipsized.length, pad + iconSize + gap, baseline, titlePaint)
            }
            titlePaint.textAlign = Paint.Align.LEFT
        }
    }

    override fun performClick(): Boolean {
        if (!hasOffer || !shown || !isClickable) return false
        return super.performClick()
    }

    fun cancelPressed() {
        isPressed = false
        swiped = false
        downInside = false
        touchSequenceActive = false
        invalidate()
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!hasOffer || !isClickable) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeDownX = event.x
                swipeDownY = event.y
                swiped = false
                downInside = true
                touchSequenceActive = true
                isPressed = true
                onPressStart?.invoke()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - swipeDownX
                val dy = event.y - swipeDownY
                if (onSwipe != null && !swiped && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.2f) {
                    swiped = true
                    isPressed = false
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                if (swiped) {
                    swiped = false
                    touchSequenceActive = false
                    val dir = if (event.x < swipeDownX) -1 else 1
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    invalidate()
                    onSwipe?.invoke(dir)
                    return true
                }
                val inside = animationXInside(event.x, event.y)
                invalidate()
                // Keep touchSequenceActive true during performClick so the listener uses the
                // ACTION_DOWN capture and never overwrites it with a newer offer.
                if (downInside && inside) performClick()
                touchSequenceActive = false
                downInside = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelPressed()
                return true
            }
        }
        return true
    }

    private fun animationXInside(x: Float, y: Float): Boolean = x >= 0f && x <= width && y >= 0f && y <= height

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!hasOffer) return
        val label = fullActionLabel()
        info.contentDescription = label
        // Never expose clipboard preview content in accessibility actions.
        info.isClickable = true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
    }

    private fun inspect() {
        // Nothing beyond layout direction for host drawing.
    }

    companion object {
        const val MAX_FONT_SCALE = 1.3f
    }
}
