package org.iosclone.keyboard.dictionary

import org.iosclone.keyboard.layout.KeyDefinition
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardLayout
import org.iosclone.keyboard.layout.KeyboardMode
import kotlin.math.ln

/**
 * iOS-style predictive key hitboxes: resolves an ambiguous tap between nearby letter
 * keys with the next-character probabilities for the current prefix and context:
 *
 *     score(key) = ln P(touch | key) + λ · ln P(key | prefix, context)
 *
 * P(touch | key) comes from [NoisyChannel] (distance from the touch to the key centre);
 * P(key | prefix, context) is cached by the input method after each character. Only
 * letter keys on letter pages are considered, and only while the touch is within
 * [BOUNDARY_MARGIN_FRACTION] of a key's edge. A tap near a key's centre has only one
 * candidate and keeps its geometric key. With no probabilities (dictionary loading,
 * predictions off, non-letter page) [resolve] returns the static [KeyboardLayout.findKeyAt]
 * result unchanged.
 */
object PredictiveHitResolver {
    /** Weight of the language model compared with the spatial touch cost. */
    const val LANGUAGE_WEIGHT = 1.0

    /** Part of a key's width around its edge where a neighbour is an ambiguous candidate. */
    const val BOUNDARY_MARGIN_FRACTION = 0.25f

    /** Probability floor for letters the predictions do not list, so ln P stays finite. */
    const val MIN_PROBABILITY = 1e-4

    private val channel = NoisyChannel()

    fun resolve(
        layout: KeyboardLayout,
        x: Float,
        y: Float,
        probabilities: Map<Char, Double>?,
        languageWeight: Double = LANGUAGE_WEIGHT,
        boundaryMarginFraction: Float = BOUNDARY_MARGIN_FRACTION
    ): KeyDefinition? {
        val geometric = layout.findKeyAt(x, y) ?: return null
        if (probabilities.isNullOrEmpty()) return geometric
        if (layout.mode != KeyboardMode.LOWERCASE && layout.mode != KeyboardMode.UPPERCASE && layout.mode != KeyboardMode.CAPS_LOCK) return geometric
        val geometricChar = letterOf(geometric) ?: return geometric
        if (probabilities.values.none { it > 0.0 }) return geometric

        val keyWidth = geometric.bounds.width()
        val margin = if (keyWidth > 0f) keyWidth * boundaryMarginFraction else 0f
        val candidates = ArrayList<KeyDefinition>(4)
        candidates += geometric
        for (row in layout.rows) for (key in row) {
            if (key === geometric || letterOf(key) == null) continue
            val b = key.bounds
            val dx = maxOf(b.left - x, 0f, x - b.right)
            val dy = maxOf(b.top - y, 0f, y - b.bottom)
            if (dx <= margin && dy <= margin) candidates += key
        }
        if (candidates.size < 2) return geometric
        if (candidates.none { (probabilities[letterOf(it)] ?: 0.0) > 0.0 }) return geometric

        val keys = layout.keyMatrix
        val kw = channel.keyWidth(keys).takeIf { it > 0f } ?: keyWidth
        if (kw <= 0f) return geometric
        val touch = TouchPoint(geometricChar, x, y, 0L)

        fun score(key: KeyDefinition): Double {
            val c = letterOf(key) ?: return Double.NEGATIVE_INFINITY
            val p = maxOf(probabilities[c] ?: 0.0, MIN_PROBABILITY)
            return -channel.touchCost(touch, c, keys, kw) + languageWeight * ln(p)
        }

        var best = geometric
        var bestScore = score(geometric)
        for (key in candidates) {
            if (key === geometric) continue
            val s = score(key)
            if (s > bestScore + 1e-9) { best = key; bestScore = s }
        }
        return best
    }

    /** Lowercase letter of a single-character letter key, else null (modifiers, space, symbols). */
    private fun letterOf(key: KeyDefinition): Char? =
        if (key.keyType == KeyType.CHARACTER && key.label.length == 1 && key.label[0].isLetter()) key.label[0].lowercaseChar() else null
}
