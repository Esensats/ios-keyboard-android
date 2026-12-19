package org.iosclone.keyboard

import org.iosclone.keyboard.dictionary.PredictiveHitResolver
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardLayout
import org.iosclone.keyboard.layout.KeyboardLayoutFactory
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unit tests for the predictive tap scoring and hit resolution (no keyboard service needed). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PredictiveHitResolverTest {
    private val d = 3f

    private fun layout(): KeyboardLayout =
        KeyboardLayoutFactory.createLayout(LanguageLayout.QWERTY, KeyboardMode.LOWERCASE)
            .apply { measure(393f * d, 300f * d, d, 20f * d) }

    private fun KeyboardLayout.key(label: String) =
        rows.flatten().first { it.keyType == KeyType.CHARACTER && it.label.equals(label, true) }

    private fun labelOf(l: KeyboardLayout, x: Float, y: Float, probs: Map<Char, Double>?): String? =
        PredictiveHitResolver.resolve(l, x, y, probs)?.label?.lowercase()

    @Test fun ambiguousTapResolvesDifferentlyForTwoPrefixes() {
        val l = layout()
        val e = l.key("e").bounds
        val r = l.key("r").bounds
        // A tap just inside e, 1.5 dp from its right edge: inside the boundary zone of both keys.
        val x = (e.right + r.left) / 2f - 1f * d
        val y = e.centerY()

        val afterTh = mapOf('e' to 0.73, 'a' to 0.11, 'i' to 0.10, 'r' to 0.06)
        val afterOu = mapOf('t' to 0.54, 'r' to 0.45, 'e' to 0.001, 'o' to 0.009)
        assertEquals("th should favour e", "e", labelOf(l, x, y, afterTh))
        assertEquals("ou should favour r", "r", labelOf(l, x, y, afterOu))
        // Without predictions the same point is the static geometric key (e).
        assertEquals("e", l.findKeyAt(x, y)?.label?.lowercase())
        assertEquals("no predictions -> static", "e", labelOf(l, x, y, null))
        assertEquals("empty predictions -> static", "e", labelOf(l, x, y, emptyMap()))
    }

    @Test fun centreTapKeepsItsKeyEvenWithStrongPredictionForNeighbour() {
        val l = layout()
        val r = l.key("r").bounds
        val afterTh = mapOf('e' to 0.99, 'r' to 0.01)
        // Centre of r: too far from e's edge to be ambiguous.
        assertEquals("r", labelOf(l, r.centerX(), r.centerY(), afterTh))
        // Even a tap 5 dp inside r's left edge is outside the bounded boundary zone.
        assertEquals("r", labelOf(l, r.left + 5f * d, r.centerY(), afterTh))
        // A tap on the boundary itself is ambiguous and follows the prediction.
        val e = l.key("e").bounds
        val boundary = (e.right + r.left) / 2f
        assertEquals("e", labelOf(l, boundary, r.centerY(), afterTh))
    }

    @Test fun nonLetterKeysAndNonLetterPagesAreNeverChanged() {
        val l = layout()
        val space = l.rows.flatten().first { it.keyType == KeyType.SPACE }.bounds
        val delete = l.rows.flatten().first { it.keyType == KeyType.DELETE }.bounds
        val probs = mapOf('a' to 0.9, 's' to 0.1)
        assertEquals(KeyType.SPACE, PredictiveHitResolver.resolve(l, space.centerX(), space.centerY(), probs)?.keyType)
        assertEquals(KeyType.DELETE, PredictiveHitResolver.resolve(l, delete.centerX(), delete.centerY(), probs)?.keyType)
        // On the number page even a character key keeps static geometry.
        val numbers = KeyboardLayoutFactory.createLayout(LanguageLayout.QWERTY, KeyboardMode.NUMERIC)
            .apply { measure(393f * d, 300f * d, d, 20f * d) }
        val one = numbers.rows.flatten().first { it.keyType == KeyType.CHARACTER && it.label == "1" }
        val two = numbers.rows.flatten().first { it.keyType == KeyType.CHARACTER && it.label == "2" }
        val x = one.bounds.right - 1f * d
        assertEquals("1", numbers.findKeyAt(x, one.bounds.centerY())?.label)
        val got = PredictiveHitResolver.resolve(numbers, x, one.bounds.centerY(), mapOf('1' to 0.01, '2' to 0.99))
        assertEquals(one.label, got?.label)
    }

    @Test fun resolutionDoesNotMutateLayoutGeometry() {
        val l = layout()
        val e = l.key("e")
        val r = l.key("r")
        val eb = android.graphics.RectF(e.bounds)
        val et = android.graphics.RectF(e.touchBounds)
        val rb = android.graphics.RectF(r.bounds)
        val rt = android.graphics.RectF(r.touchBounds)
        val matrix = l.keyMatrix.toMap()
        val boundary = (e.bounds.right + r.bounds.left) / 2f
        PredictiveHitResolver.resolve(l, boundary, e.bounds.centerY(), mapOf('e' to 0.9, 'r' to 0.1))
        assertEquals(eb, e.bounds)
        assertEquals(et, e.touchBounds)
        assertEquals(rb, r.bounds)
        assertEquals(rt, r.touchBounds)
        assertEquals(matrix.keys, l.keyMatrix.keys)
        for ((c, centre) in matrix) {
            val now = l.keyMatrix[c]!!
            assertTrue("centre $c unchanged", centre.x == now.x && centre.y == now.y)
        }
    }
}
