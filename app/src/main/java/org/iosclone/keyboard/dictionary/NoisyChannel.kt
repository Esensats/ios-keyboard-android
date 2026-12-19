package org.iosclone.keyboard.dictionary

import kotlin.math.hypot
import kotlin.math.min

/**
 * Typing-error model for autocorrect (a "noisy channel"): how unlikely it is, in nats
 * (−ln probability), that a finger aiming for [intended] produced [typed].
 *
 * Every typed letter is a touch near a key. With real touch points the cost of reading
 * it as letter c grows with the squared distance from the touch to c's key (a slip onto
 * the next key lands near the border, so it's cheap; a far key is expensive). Without
 * touch points the key layout stands in. Missing / extra letters, swapped letters and
 * slipped double letters have their own costs.
 */
class NoisyChannel(private val t: Costs = Costs()) {

    data class Costs(
        val touchScale: Double = 3.0,   // cost per (distance / key width)²
        val subBase: Double = 0.3,      // any letter other than the key that was hit
        val delete: Double = 1.5,       // a letter of the word wasn't typed
        val deleteDouble: Double = 0.5, // …the second of a double letter
        val insert: Double = 4.0,       // an extra letter was typed
        val insertDouble: Double = 1.5, // …the same letter twice
        val insertNeighbour: Double = 3.0, // …a neighbour of the letter before or after
        val transpose: Double = 1.0,
        val apostrophe: Double = 0.2,   // "dont" for "don't"
        val accent: Double = 0.35,      // the plain letter for an accented one
        val vowel: Double = 3.0         // one vowel for another ("hoppens", "seperate"): a spelling slip, not a finger slip
    )

    private val VOWELS = "aeiouyаеёиоуыэюяәіөүұ"

    private val layout: Map<Char, Pair<Float, Float>> = run {
        val m = HashMap<Char, Pair<Float, Float>>()
        val rows = listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f)
        rows.forEachIndexed { r, (keys, off) -> keys.forEachIndexed { i, c -> m[c] = (i + off) to r.toFloat() } }
        // Cyrillic rows (Russian layout; Kazakh compact letters sit on their Russian parent key).
        val cyr = listOf("йцукенгшщзхъ" to 0f, "фывапролджэ" to 0.5f, "ячсмитьбю" to 1.5f)
        cyr.forEachIndexed { r, (keys, off) -> keys.forEachIndexed { i, c -> m[c] = (i + off) to r.toFloat() } }
        m['ё'] = m['е']!!
        for ((kid, parent) in listOf('ә' to 'а', 'і' to 'и', 'ң' to 'н', 'ғ' to 'г', 'ү' to 'у', 'ұ' to 'у', 'қ' to 'к', 'ө' to 'о', 'һ' to 'х'))
            m[kid] = m[parent]!!
        m
    }

    /** Squared distance in key widths between the touch for typed[i] and the key of [c]. */
    private fun z2(typedChar: Char, touch: TouchPoint?, c: Char, keys: Map<Char, KeyCenter>?, kw: Float): Double {
        if (touch != null && keys != null && kw > 0f) {
            val k = keys[c] ?: return 9.0
            val dx = (touch.x - k.x) / kw; val dy = (touch.y - k.y) / kw
            return (dx * dx + dy * dy).toDouble()
        }
        if (typedChar == c) return 0.04
        val a = layout[typedChar] ?: return 9.0
        val b = layout[c] ?: return 9.0
        // Without touch data, assume the touch was a little off the registered key towards the other one.
        val d = hypot(a.first - b.first, a.second - b.second) - 0.25f
        return (d * d).toDouble().coerceAtLeast(0.0) + 0.04
    }

    private fun neighbours(a: Char, b: Char): Boolean {
        val p = layout[a] ?: return false
        val q = layout[b] ?: return false
        return hypot(p.first - q.first, p.second - q.second) < 1.2f
    }

    private fun base(c: Char): Char {
        // Kazakh-specific letters sit on their Russian counterpart on the compact layout
        // (and are a single slip away on the dedicated row): treat them like accents.
        val kazakh = when (c) {
            'ә' -> 'а'
            'і' -> 'и'
            'ң' -> 'н'
            'ғ' -> 'г'
            'ү', 'ұ' -> 'у'
            'қ' -> 'к'
            'ө' -> 'о'
            'һ' -> 'х'
            'ъ' -> 'ь'
            else -> c
        }
        return java.text.Normalizer.normalize(kazakh.toString(), java.text.Normalizer.Form.NFD).firstOrNull()?.let { if (it == 'ı') 'i' else it } ?: kazakh
    }

    fun keyWidth(keys: Map<Char, KeyCenter>?): Float {
        val q = keys?.get('q') ?: return 0f
        val w = keys['w'] ?: return 0f
        return hypot(w.x - q.x, w.y - q.y)
    }

    /**
     * −ln P(touch | key), up to a constant: the squared distance from the touch to the
     * key's centre in key widths, scaled by [Costs.touchScale]. Used by predictive key
     * hitboxes to compare nearby keys for one finger position (same model as autocorrect).
     */
    fun touchCost(touch: TouchPoint, key: Char, keys: Map<Char, KeyCenter>?, kw: Float = keyWidth(keys)): Double {
        if (keys == null || kw <= 0f) return 0.0
        val k = keys[key] ?: return 9.0 * t.touchScale
        val dx = (touch.x - k.x) / kw
        val dy = (touch.y - k.y) / kw
        return t.touchScale * (dx * dx + dy * dy).toDouble()
    }

    /**
     * Cost of [typed] given the user meant [intended] (both lowercase). [touches] must
     * match [typed] letter for letter, else the layout is used.
     */
    fun cost(typed: String, intended: String, touches: List<TouchPoint>? = null, keys: Map<Char, KeyCenter>? = null, kw: Float = keyWidth(keys)): Double {
        val n = typed.length; val m = intended.length
        val useTouch = touches != null && touches.size == n && keys != null && kw > 0f
        val dp = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) dp[i][0] = dp[i - 1][0] + insertCost(typed, i - 1, null)
        for (j in 1..m) dp[0][j] = dp[0][j - 1] + deleteCost(intended, j - 1)
        for (i in 1..n) {
            val tc = typed[i - 1]
            val touch = if (useTouch) touches!![i - 1] else null
            // How well the touch fits the key that was actually registered (the baseline).
            val own = t.touchScale * z2(tc, touch, tc, keys, kw)
            for (j in 1..m) {
                val ic = intended[j - 1]
                val sub = if (ic == tc) 0.0
                else if (!ic.isLetter() || !tc.isLetter()) 6.0
                // A letter typed without its accent ("dziekuje" → "dziękuję", "tesekkur" → "teşekkür").
                else if (base(ic) == base(tc)) t.accent
                else (t.subBase + t.touchScale * z2(tc, touch, ic, keys, kw) - own).coerceAtLeast(0.3).let { c ->
                    if (ic in VOWELS && tc in VOWELS) minOf(c, t.vowel) else c
                }
                var best = dp[i - 1][j - 1] + sub
                best = min(best, dp[i - 1][j] + insertCost(typed, i - 1, intended.getOrNull(j - 1)))
                best = min(best, dp[i][j - 1] + deleteCost(intended, j - 1))
                if (i > 1 && j > 1 && typed[i - 1] == intended[j - 2] && typed[i - 2] == intended[j - 1] && typed[i - 1] != typed[i - 2])
                    best = min(best, dp[i - 2][j - 2] + t.transpose)
                dp[i][j] = best
            }
        }
        return dp[n][m]
    }

    private fun deleteCost(intended: String, j: Int): Double {
        val c = intended[j]
        return when {
            c == '\'' -> t.apostrophe
            j > 0 && intended[j - 1] == c -> t.deleteDouble
            else -> t.delete
        }
    }

    private fun insertCost(typed: String, i: Int, nextIntended: Char?): Double {
        val c = typed[i]
        val prev = typed.getOrNull(i - 1)
        return when {
            prev == c -> t.insertDouble
            (prev != null && neighbours(prev, c)) || (nextIntended != null && neighbours(nextIntended, c)) -> t.insertNeighbour
            else -> t.insert
        }
    }
}
