package org.iosclone.keyboard.ui

import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import org.iosclone.keyboard.dictionary.DictionaryEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Predictive key hitboxes through the real keyboard service and real touch events:
 * the same ambiguous coordinate resolves by prefix/context, a centre tap stays put,
 * and turning the feature or predictions off keeps static geometry.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PredictiveHitboxesTest {
    private fun harness(configure: org.iosclone.keyboard.settings.KeyboardPreferences.() -> Unit = {}): TypingHarness =
        TypingHarness(EditorInfo.TYPE_CLASS_TEXT) {
            autoCapitalizationEnabled = false
            configure(this)
        }

    /** Ambiguous point near the e/r boundary: 1 dp inside e's right edge (still in both keys' boundary zone). */
    private fun ambiguousPoint(h: TypingHarness): Pair<Float, Float> {
        val d = h.root.resources.displayMetrics.density
        val e = h.keyLabeled("e").bounds
        val r = h.keyLabeled("r").bounds
        val boundary = (e.right + r.left) / 2f
        return (boundary - 1f * d) to e.centerY()
    }

    private fun tapAt(h: TypingHarness, x: Float, y: Float) {
        val kb = h.keyboard
        val t = 10_000L
        kb.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        h.idle(55)
        kb.dispatchTouchEvent(MotionEvent.obtain(t, t + 55, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(90)
    }

    @Test fun sameAmbiguousTapResolvesDifferentlyForTwoPrefixes() {
        val th = harness()
        val (x, y) = ambiguousPoint(th)
        th.tapType("th")
        tapAt(th, x, y)
        assertEquals("the", th.text)

        val ou = harness()
        val (x2, y2) = ambiguousPoint(ou)
        assertEquals("same geometry", x, x2, 0.5f)
        assertEquals("same geometry", y, y2, 0.5f)
        ou.tapType("ou")
        tapAt(ou, x, y)
        assertEquals("our", ou.text)
    }

    @Test fun centreTapKeepsItsLetter() {
        val h = harness()
        h.tapType("th")
        val r = h.keyLabeled("r").bounds
        tapAt(h, r.centerX(), r.centerY())
        assertEquals("thr", h.text)
    }

    @Test fun disabledSettingUsesStaticGeometry() {
        val h = harness { predictiveHitboxesEnabled = false }
        val (x, y) = ambiguousPoint(h)
        h.tapType("ou")
        tapAt(h, x, y)
        // Static geometry at this point is e (1 dp inside its right edge).
        assertEquals("oue", h.text)
    }

    @Test fun predictiveTextOffFallsBackToStaticGeometry() {
        val h = harness { predictiveTextEnabled = false }
        val (x, y) = ambiguousPoint(h)
        h.tapType("ou")
        tapAt(h, x, y)
        assertEquals("oue", h.text)
    }

    @Test fun nextCharProbabilitiesUsePrefixAndContext() {
        val h = harness()
        val engine = DictionaryEngine.shared(h.service)
        val th = engine.nextCharProbabilities("th", emptyList())
        val ou = engine.nextCharProbabilities("ou", emptyList())
        assertTrue("th: $th", (th['e'] ?: 0.0) > (th['r'] ?: 0.0) * 3)
        assertTrue("ou: $ou", (ou['r'] ?: 0.0) > (ou['e'] ?: 0.0) * 100)
        assertEquals("probabilities sum to 1", 1.0, th.values.sum(), 0.001)

        val afterThank = engine.nextCharProbabilities("", listOf("thank"))
        val afterLetMe = engine.nextCharProbabilities("", listOf("let", "me"))
        assertTrue("thank: $afterThank", (afterThank['y'] ?: 0.0) > (afterThank.filterKeys { it != 'y' }.values.maxOrNull() ?: 0.0))
        assertTrue("let me: $afterLetMe", (afterLetMe['k'] ?: 0.0) > (afterLetMe.filterKeys { it != 'k' }.values.maxOrNull() ?: 0.0))
        assertTrue("context changes predictions: $afterThank vs $afterLetMe", afterThank != afterLetMe)

        // Unknown prefix has no prediction: the resolver falls back to static geometry.
        assertTrue(engine.nextCharProbabilities("zzzzqx", emptyList()).isEmpty())
    }
}
