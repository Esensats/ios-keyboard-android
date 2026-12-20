package org.iosclone.keyboard.view

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import org.iosclone.keyboard.theme.ColorMath
import org.iosclone.keyboard.theme.ThemeColors
import kotlin.math.abs

/**
 * Tools bar (1.6.0, horizontal since 1.6.1): the ⋮ key's glass capsule. One round icon per
 * tool (next keyboard, emoji, dictation, translate, clipboard, floating keyboard, settings),
 * spaced out in a row over the prediction bar. It always stays inside the keyboard, so it
 * never covers the app's text field, and it can be dragged anywhere within the keyboard
 * (it remembers where). A tap on an icon closes the bar and opens that tool.
 */
class ToolsBar(private val context: Context, private val theme: ThemeColors) {
    /** [keepOpen]: editing tools (arrows, copy…) leave the bar up; [active]: a toggle that is on (tinted). */
    data class Tool(val icon: String, val description: String, val keepOpen: Boolean = false, val active: (() -> Boolean)? = null, val action: () -> Unit)

    private val tools = mutableListOf<Tool>()
    private var popup: PopupWindow? = null
    private val d = context.resources.displayMetrics.density

    fun tool(icon: String, description: String, action: () -> Unit) = apply { tools += Tool(icon, description, action = action) }
    fun tool(icon: String, description: String, keepOpen: Boolean, active: (() -> Boolean)? = null, action: () -> Unit) =
        apply { tools += Tool(icon, description, keepOpen, active, action) }
    private val buttons = mutableListOf<Pair<ImageView, Tool>>()

    val isShowing: Boolean get() = popup?.isShowing == true
    fun dismiss() = popup?.dismiss()
    fun descriptionsForTest(): List<String> = tools.map { it.description }
    fun popupForTest(): PopupWindow? = popup
    /** Where the bar is, in the window (tests). */
    fun positionForTest(): Pair<Int, Int> = shownX to shownY

    private var shownX = 0
    private var shownY = 0
    /** Inside this rectangle (window coordinates) the bar is placed and dragged. */
    private val area = Rect()

    /** Button size for [availableWidth] px: 46dp, smaller on narrow screens so all of them fit. */
    private fun buttonPx(availableWidth: Int, perRow: Int = tools.size): Int {
        val pad = (12 * d).toInt()
        val gap = (8 * d).toInt()
        val fit = if (availableWidth <= 0 || perRow <= 0) Int.MAX_VALUE else (availableWidth - pad - gap * perRow) / perRow
        return minOf((46 * d).toInt(), fit).coerceAtLeast((32 * d).toInt())
    }

    /** How many buttons go in one row: all of them, unless they'd get smaller than 38dp (then they wrap). */
    private fun perRow(availableWidth: Int): Int {
        if (availableWidth <= 0 || tools.size <= 1) return tools.size.coerceAtLeast(1)
        val pad = (12 * d).toInt(); val gap = (8 * d).toInt()
        val fits = ((availableWidth - pad) / ((38 * d).toInt() + gap)).coerceAtLeast(1)
        if (fits >= tools.size) return tools.size
        val rows = (tools.size + fits - 1) / fits
        return (tools.size + rows - 1) / rows
    }

    /** Rows the bar uses for [availableWidth] (tests). */
    fun rowsForTest(availableWidth: Int): Int { val n = perRow(availableWidth); return (tools.size + n - 1) / n }

    /** Builds the capsule (also used by screenshot tests). [availableWidth] = room it may use. */
    fun buildContent(availableWidth: Int = 0): LinearLayout {
        val n = perRow(availableWidth)
        val size = buttonPx(availableWidth, n)
        buttons.clear()
        val root = DragLayout(context).apply {
            orientation = if (n < tools.size) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(if (theme.isDark) 0xFC2C2C2E.toInt() else 0xFCFFFFFF.toInt())
                cornerRadius = 40f * d
                setStroke(maxOf(1, (0.7f * d).toInt()), if (theme.isDark) 0x29FFFFFF else 0x14000000)
            }
            elevation = 18f * d
            val p = (6 * d).toInt()
            setPadding(p, p, p, p)
        }
        if (n >= tools.size) for (t in tools) root.addView(button(t, size))
        else for (chunk in tools.chunked(n)) root.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                val m = (2 * d).toInt(); setMargins(0, m, 0, m)
            }
            for (t in chunk) addView(button(t, size))
        })
        refreshStates()
        return root
    }

    /** Re-tints toggle tools (autocorrect, incognito) after one is tapped. */
    fun refreshStates() {
        for ((v, t) in buttons) {
            val on = t.active?.invoke() == true
            v.setColorFilter(if (on) (if (theme.isDark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()) else theme.textPrimary)
            v.isSelected = on
            v.alpha = if (t.active != null && !on) 0.75f else 1f
        }
    }

    /** Taps the tool with [description] (tests). */
    fun tapForTest(description: String) { buttons.firstOrNull { it.second.description == description }?.first?.performClick() }

    private fun button(t: Tool, size: Int): View = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(size, size).apply { val m = (4 * d).toInt(); setMargins(m, 0, m, 0) }
        val id = context.resources.getIdentifier(t.icon, "drawable", context.packageName)
        if (id != 0) setImageResource(id)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val p = (size * 0.26f).toInt()
        setPadding(p, p, p, p)
        setColorFilter(theme.textPrimary)
        contentDescription = t.description
        background = RippleDrawable(
            ColorStateList.valueOf(if (theme.isDark) 0x33FFFFFF else ColorMath.withAlpha(0xFF787880.toInt(), 0x40)),
            null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        isClickable = true
        setOnClickListener {
            if (!t.keepOpen) popup?.dismiss()
            t.action()
            if (t.keepOpen) refreshStates()
        }
    }.also { buttons += it to t }

    /**
     * Shows the bar inside [bounds] (the whole keyboard, prediction bar included): centred at
     * its top, over the prediction bar, or where the user last dragged it.
     */
    fun show(bounds: View) {
        if (bounds.windowToken == null || tools.isEmpty() || bounds.width <= 0) return
        val loc = IntArray(2)
        bounds.getLocationInWindow(loc)
        val margin = (6 * d).toInt()
        area.set(loc[0] + margin, loc[1] + margin, loc[0] + bounds.width - margin, loc[1] + bounds.height - margin)
        val content = buildContent(area.width())
        content.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val w = minOf(content.measuredWidth, area.width()); val h = content.measuredHeight
        // Never focusable: focus would leave the app's text field and Android would hide the keyboard.
        popup = PopupWindow(content, w, h, false).apply {
            isFocusable = false
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation = 18f * d
            isClippingEnabled = false
            setOnDismissListener { open.remove(this@ToolsBar); onVisibilityChanged?.invoke() }
        }
        val defX = area.left + (area.width() - w) / 2
        val defY = area.top
        val x = clampX((if (savedFraction != null) area.left + (savedFraction!!.first * (area.width() - w)).toInt() else defX), w)
        val y = clampY((if (savedFraction != null) area.top + (savedFraction!!.second * (area.height() - h).coerceAtLeast(0)).toInt() else defY), h)
        shownX = x; shownY = y
        try {
            popup?.showAtLocation(bounds, Gravity.NO_GRAVITY, x, y)
            open.add(this)
            onVisibilityChanged?.invoke()
            content.pivotX = w / 2f; content.pivotY = h / 2f
            content.scaleX = 0.8f; content.scaleY = 0.8f; content.alpha = 0f
            content.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(if (Motion.speed == 0f) 0L else (200f / Motion.speed).toLong().coerceAtMost(400L))
                .setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
        } catch (_: Exception) {
        }
    }

    private fun clampX(x: Int, w: Int) = if (area.width() <= w) area.left else x.coerceIn(area.left, area.right - w)
    private fun clampY(y: Int, h: Int) = if (area.height() <= h) area.top else y.coerceIn(area.top, area.bottom - h)

    /** Moves the bar by ([dx], [dy]) px, kept inside the keyboard, and remembers where. */
    fun dragBy(dx: Int, dy: Int) {
        val p = popup ?: return
        val w = p.width; val h = p.height
        shownX = clampX(shownX + dx, w); shownY = clampY(shownY + dy, h)
        try { p.update(shownX, shownY, -1, -1) } catch (_: Exception) {}
        val fx = if (area.width() > w) (shownX - area.left).toFloat() / (area.width() - w) else 0.5f
        val fy = if (area.height() > h) (shownY - area.top).toFloat() / (area.height() - h) else 0f
        savedFraction = fx to fy
    }

    /** Drags the whole bar once a finger has moved past the touch slop (taps still reach the icons). */
    private inner class DragLayout(context: Context) : LinearLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f; private var downY = 0f
        private var lastX = 0f; private var lastY = 0f
        private var dragging = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; lastX = downX; lastY = downY; dragging = false }
                MotionEvent.ACTION_MOVE -> if (!dragging && (abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop)) {
                    dragging = true; lastX = ev.rawX; lastY = ev.rawY
                }
            }
            return dragging
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; lastX = downX; lastY = downY; return true }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop)) dragging = true
                    if (dragging) {
                        dragBy((ev.rawX - lastX).toInt(), (ev.rawY - lastY).toInt())
                        lastX += (ev.rawX - lastX).toInt(); lastY += (ev.rawY - lastY).toInt()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return true
        }
    }

    companion object {
        private val open = java.util.Collections.newSetFromMap(java.util.WeakHashMap<ToolsBar, Boolean>())
        /** Where the user dragged the bar: 0..1 across and down the keyboard (null = centred at the top). */
        @JvmStatic var savedFraction: Pair<Float, Float>? = null
        @JvmStatic var onVisibilityChanged: (() -> Unit)? = null
        fun anyShowing(): Boolean = open.any { it.popup?.isShowing == true }
        fun dismissAll() { for (b in open.toList()) try { b.popup?.dismiss() } catch (_: Exception) {}; open.clear(); onVisibilityChanged?.invoke() }
        fun lastForTest(): ToolsBar? = open.lastOrNull()
    }
}
