package org.iosclone.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import org.iosclone.keyboard.layout.KeyDefinition
import org.iosclone.keyboard.theme.ThemeColors

/**
 * Top-level overlay view that spans across the entire keyboard layout,
 * including above the suggestion strip.
 * Renders key magnifier balloons and long-press accent popups without
 * any view clipping or obstruction from sibling views.
 */
class KeyPopupOverlayView(context: Context) : View(context) {

    private val magnifierPopup = KeyMagnifierPopup()
    val cursorLoupe = CursorLoupe(context.resources.displayMetrics.density)

    private var activeKey: KeyDefinition? = null
    private var isLongPress = false
    private var currentTheme: ThemeColors = ThemeColors.Light
    private var keyboardView: IOSKeyboardView? = null

    /** Fired when key popups / floating cursor loupe appear, move, or disappear. */
    var onActivePopupChanged: (() -> Unit)? = null
    private var lastActive = false

    init {
        isClickable = false
        isFocusable = false
        visibility = View.VISIBLE
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        setWillNotDraw(false)
    }

    fun setTheme(theme: ThemeColors) {
        this.currentTheme = theme
        invalidate()
    }

    fun showMagnifier(key: KeyDefinition, originView: IOSKeyboardView) {
        this.keyboardView = originView
        this.activeKey = key
        this.isLongPress = false
        magnifierPopup.onKeyDown(key)
        invalidate()
        notifyPopupState()
    }

    fun hideMagnifier() {
        if (!isLongPress) {
            activeKey = null
            invalidate()
            notifyPopupState()
        }
    }


    /** Floating text loupe above the app's cursor (space-bar trackpad). Coordinates: this view. */
    fun showCursorLoupe(x: Float, top: Float, height: Float, before: String, after: String) {
        cursorLoupe.show(x, top, height, before, after)
        invalidate()
        notifyPopupState()
    }

    fun hideCursorLoupe() {
        if (cursorLoupe.visible) { cursorLoupe.hide(); invalidate(); notifyPopupState() }
    }

    private fun notifyPopupState() {
        val active = activeKey != null || cursorLoupe.visible
        if (active || lastActive) onActivePopupChanged?.invoke()
        lastActive = active
    }

    val hasActivePopup: Boolean get() = activeKey != null || cursorLoupe.visible

    /** Bounds of active popups in this overlay's local coordinates; false when none. */
    fun activePopupBounds(out: RectF): Boolean {
        var any = false
        if (cursorLoupe.visible && !cursorLoupe.bounds.isEmpty) {
            out.set(cursorLoupe.bounds)
            any = true
        }
        val key = activeKey
        val origin = keyboardView
        if (key != null && origin != null) {
            val density = resources.displayMetrics.density
            var offsetX = 0f
            var offsetY = 0f
            var v: View? = origin
            while (v != null && v !== this.parent && v !== this) {
                offsetX += v.x; offsetY += v.y; v = v.parent as? View
            }
            val b = key.bounds
            val bubbleW = b.width() * 1.42f
            val bubbleH = b.height() * 1.18f
            val margin = 3f * density
            var left = b.centerX() - bubbleW / 2f
            left = left.coerceIn(margin, maxOf(margin, origin.width - margin - bubbleW))
            val r = RectF(offsetX + left, offsetY + b.top - bubbleH + 2f * density,
                offsetX + left + bubbleW, offsetY + b.bottom)
            if (!any) out.set(r) else out.union(r)
            any = true
        }
        return any
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        cursorLoupe.draw(canvas, currentTheme, width.toFloat())
        val key = activeKey ?: return
        val origin = keyboardView ?: return
        val density = resources.displayMetrics.density

        // Compute local relative coordinate offset directly without WindowManager IPC
        var offsetX = 0f
        var offsetY = 0f
        var v: View? = origin
        while (v != null && v !== this.parent && v !== this) {
            offsetX += v.x
            offsetY += v.y
            v = v.parent as? View
        }

        canvas.save()
        canvas.translate(offsetX, offsetY)

        magnifierPopup.draw(canvas, key, currentTheme, density, origin.width.toFloat())

        canvas.restore()
        if (magnifierPopup.isAnimating()) postInvalidateOnAnimation()
    }
}
