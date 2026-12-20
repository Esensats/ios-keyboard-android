package org.iosclone.keyboard.autofill

import android.graphics.Color
import org.iosclone.keyboard.theme.ColorMath
import org.iosclone.keyboard.theme.ThemeColors
import kotlin.math.max
import kotlin.math.min

/** Opaque provider-chip / paste-pill colours, contrast-checked against the actual fill. */
data class ChipTokens(val fill: Int, val title: Int, val subtitle: Int) {
  companion object {
    /** Stock light/dark tokens; custom themes get an opaque composite with WCAG fallback. */
    fun forTheme(theme: ThemeColors): ChipTokens {
        if (theme == ThemeColors.Light) {
            return ChipTokens(fill = 0xFFFFFFFF.toInt(), title = 0xFF3A3A3C.toInt(), subtitle = 0xFF717173.toInt())
        }
        if (theme == ThemeColors.Dark) {
            return ChipTokens(fill = 0xFF48484A.toInt(), title = 0xFFE5E5EA.toInt(), subtitle = 0xFFC7C7CC.toInt())
        }
        val backdrop = if (theme.isDark) Color.BLACK else Color.WHITE
        val source = if (ColorMath.alpha(theme.suggestionAutocorrectBackground) > 0) theme.suggestionAutocorrectBackground else theme.keyBackground
        val fill = compositeOpaque(source, backdrop)
        val title = if (contrastRatio(theme.suggestionStripText, fill) >= MIN_CONTRAST) {
            withAlpha(theme.suggestionStripText, 0xFF)
        } else {
            val blackContrast = contrastRatio(Color.BLACK, fill)
            val whiteContrast = contrastRatio(Color.WHITE, fill)
            if (blackContrast >= whiteContrast) withAlpha(Color.BLACK, 0xFF) else withAlpha(Color.WHITE, 0xFF)
        }
        var subtitle = title
        // Start at 72% title (28% toward fill) and move toward full title until >= 4.5:1.
        var amount = 0.28f
        while (amount >= 0f) {
            val candidate = withAlpha(ColorMath.mix(title, fill, amount), 0xFF)
            if (contrastRatio(candidate, fill) >= MIN_CONTRAST) { subtitle = candidate; break }
            amount -= 0.04f
        }
        return ChipTokens(fill, withAlpha(title, 0xFF), withAlpha(subtitle, 0xFF))
    }

    fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (max(0, min(255, alpha)) shl 24)

    fun compositeOpaque(over: Int, backdrop: Int): Int {
        val a = ColorMath.alpha(over) / 255f
        val r = (ColorMath.red(over) * a + ColorMath.red(backdrop) * (1f - a) + 0.5f).toInt()
        val g = (ColorMath.green(over) * a + ColorMath.green(backdrop) * (1f - a) + 0.5f).toInt()
        val b = (ColorMath.blue(over) * a + ColorMath.blue(backdrop) * (1f - a) + 0.5f).toInt()
        return ColorMath.argb(255, r, g, b)
    }

    fun contrastRatio(fg: Int, bg: Int): Double {
        val a = ColorMath.luminance(withAlpha(fg, 255))
        val b = ColorMath.luminance(withAlpha(bg, 255))
        val hi = max(a, b)
        val lo = min(a, b)
        return (hi + 0.05) / (lo + 0.05)
    }

    const val MIN_CONTRAST = 4.5
  }
}
