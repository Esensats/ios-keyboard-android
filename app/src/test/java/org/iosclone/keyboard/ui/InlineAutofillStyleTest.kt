package org.iosclone.keyboard.ui

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.autofill.inline.Renderer
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import org.iosclone.keyboard.autofill.ChipTokens
import org.iosclone.keyboard.autofill.InlineAutofillStyle
import org.iosclone.keyboard.theme.AppearanceConfig
import org.iosclone.keyboard.theme.ThemeColors
import org.iosclone.keyboard.theme.ThemeEngine
import org.iosclone.keyboard.theme.ThemePreset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** Style/request builder and public Renderer.render fixtures for Android 11+ inline autofill. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class InlineAutofillStyleTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val density get() = ctx.resources.displayMetrics.density

    @After fun relax() { try { UiVersions.getVersions(Bundle()) } catch (_: Throwable) {} }

    private fun v1Extras(): Bundle = Renderer.getSupportedInlineUiVersionsAsBundle()

    @Test fun uiExtrasVersionCheckAndTouchExplorationDeclineInline() {
        val theme = ThemeColors.Light
        assertNull("missing uiExtras declines inline",
            InlineAutofillStyle.buildRequest(ctx, theme, 1080, false, Bundle(), 1f, density, false))
        assertNull("touch exploration declines inline",
            InlineAutofillStyle.buildRequest(ctx, theme, 1080, false, v1Extras(), 1f, density, true))
        val req = InlineAutofillStyle.buildRequest(ctx, theme, 1080, false, v1Extras(), 1f, density, false)
        assertNotNull(req)
        assertEquals(5, req!!.maxSuggestionCount)
        assertEquals(3, req.inlinePresentationSpecs.size)
        val chipPx = Math.round(36f * density)
        val minW = Math.round(48f * density)
        val maxW = Math.min(Math.round(280f * density), kotlin.math.floor(0.68f * 1080).toInt())
        for (spec in req.inlinePresentationSpecs) {
            assertEquals(minW, spec.minSize.width)
            assertEquals(chipPx, spec.minSize.height)
            assertEquals(maxW, spec.maxSize.width)
            assertEquals(chipPx, spec.maxSize.height)
            assertTrue(UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1))
        }
        // Three specs are identical, as allowed by the platform.
        assertEquals(req.inlinePresentationSpecs[0].maxSize, req.inlinePresentationSpecs[2].maxSize)
    }

    @Test fun stockAndCustomTokensAreOpaqueAndMeetWcagContrast() {
        val light = ChipTokens.forTheme(ThemeColors.Light)
        assertEquals(0xFFFFFFFF.toInt(), light.fill)
        assertEquals(0xFF3A3A3C.toInt(), light.title)
        assertTrue(light.subtitle == 0xFF717173.toInt())
        assertTrue(ChipTokens.contrastRatio(light.title, light.fill) >= 4.5)
        assertTrue(ChipTokens.contrastRatio(light.subtitle, light.fill) >= 4.5)
        val dark = ChipTokens.forTheme(ThemeColors.Dark)
        assertEquals(0xFF48484A.toInt(), dark.fill)
        assertEquals(0xFFE5E5EA.toInt(), dark.title)
        assertEquals(0xFFC7C7CC.toInt(), dark.subtitle)
        assertTrue(ChipTokens.contrastRatio(dark.title, dark.fill) >= 4.5)
        assertTrue(ChipTokens.contrastRatio(dark.subtitle, dark.fill) >= 4.5)

        val presets = listOf(ThemePreset.OCEAN, ThemePreset.SUNSET, ThemePreset.FOREST, ThemePreset.LAVENDER,
            ThemePreset.ROSE, ThemePreset.MINT, ThemePreset.GRAPHITE, ThemePreset.MIDNIGHT)
        for (base in listOf(ThemeColors.Light, ThemeColors.Dark)) {
            for (preset in presets) {
                val theme = ThemeEngine.apply(base, AppearanceConfig(customEnabled = true, preset = preset))
                val tokens = ChipTokens.forTheme(theme)
                assertEquals("opaque fill $preset", 0xFF, android.graphics.Color.alpha(tokens.fill))
                assertTrue("title contrast $preset ${ChipTokens.contrastRatio(tokens.title, tokens.fill)}",
                    ChipTokens.contrastRatio(tokens.title, tokens.fill) >= 4.5)
                assertTrue("subtitle contrast $preset", ChipTokens.contrastRatio(tokens.subtitle, tokens.fill) >= 4.5)
            }
            // Deliberately translucent low-contrast custom colours still fall back to opaque WCAG colours.
            val hostile = base.copy(
                suggestionAutocorrectBackground = 0x33123456,
                suggestionStripText = 0x22EEEEEE
            )
            val tokens = ChipTokens.forTheme(hostile)
            assertEquals(0xFF, android.graphics.Color.alpha(tokens.fill))
            assertTrue(ChipTokens.contrastRatio(tokens.title, tokens.fill) >= 4.5)
            assertTrue(ChipTokens.contrastRatio(tokens.subtitle, tokens.fill) >= 4.5)
        }
    }

    @Test fun fontScaleCappedAt130AndMeasuredLineFitsChip() {
        val chipPx = Math.round(36f * density)
        val p100 = InlineAutofillStyle.textPx(15f, density, 1f, chipPx)
        val p130 = InlineAutofillStyle.textPx(15f, density, 1.3f, chipPx)
        val p200 = InlineAutofillStyle.textPx(15f, density, 2f, chipPx)
        assertEquals(p130, p200, 0.01f)
        assertTrue("130% is larger than 100%", p130 > p100)
        val style = InlineAutofillStyle.buildStyleBundle(ctx, ChipTokens.forTheme(ThemeColors.Light), density, 2f, false, false)
        val content = content("Hello", "Subtitle")
        val v = Renderer.render(ctx, content.slice, style)!!
        val title = findText(v, "Hello")!!
        assertEquals(p130.toDouble(), title.textSize.toDouble(), 0.5)
        val paint = title.paint
        assertTrue("line fits chip", paint.fontMetrics.descent - paint.fontMetrics.ascent <= chipPx * 0.8f)
    }

    @Test fun rendererFixturesFitAt320_360_393InLightDarkRtlAndVariants() {
        val widths = listOf(320, 360, 393)
        for (dark in listOf(false, true)) {
            val theme = if (dark) ThemeColors.Dark else ThemeColors.Light
            val tokens = ChipTokens.forTheme(theme)
            for (rtl in listOf(false, true)) {
                val style = InlineAutofillStyle.buildStyleBundle(ctx, tokens, density, 1.3f, rtl, dark)
                for (wDp in widths) {
                    val content = content("Example Vault", "Vault is locked")
                    val v = Renderer.render(ctx, content.slice, style)!!
                    assertTrue("provider chip background is ripple", v.background is android.graphics.drawable.RippleDrawable)
                    val chipW = minOf(Math.round(260f * density), Math.round((wDp - 80).coerceAtLeast(120) * density))
                    val chipH = Math.round(36f * density)
                    v.measure(View.MeasureSpec.makeMeasureSpec(chipW, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(chipH, View.MeasureSpec.EXACTLY))
                    v.layout(0, 0, minOf(v.measuredWidth, chipW), chipH)
                    assertEquals(if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR, v.layoutDirection)
                    assertTrue("height fits ${v.measuredHeight}", v.measuredHeight <= chipH)
                    assertTrue("width fits ${v.measuredWidth}", v.measuredWidth <= chipW)
                    val title = findText(v, "Example Vault")!!
                    assertEquals(tokens.title, title.currentTextColor)
                    val subtitle = findText(v, "Vault is locked")!!
                    assertEquals(tokens.subtitle, subtitle.currentTextColor)
                    assertTrue(title.typeface.isBold || title.typeface.weight >= 500)
                    for (i in 0 until (v as ViewGroup).childCount) {
                        val c = v.getChildAt(i)
                        if (c.visibility != View.VISIBLE) continue
                        assertTrue("child left ${c.left}", c.left >= 0)
                        assertTrue("child right ${c.right} <= ${v.width}", c.right <= v.width + 1)
                        assertTrue("child bottom", c.bottom <= v.height + 1)
                    }
                }
            }
        }
        // Content variants: single icon, title only, subtitle only, end icon, long title + subtitle.
        val style = InlineAutofillStyle.buildStyleBundle(ctx, ChipTokens.forTheme(ThemeColors.Light), density, 1f, false, false)
        val pi = attribution()
        val icon = Icon.createWithResource(ctx, android.R.drawable.ic_lock_lock)
        val variants = listOf(
            InlineSuggestionUi.newContentBuilder(pi).setStartIcon(icon).build(),
            InlineSuggestionUi.newContentBuilder(pi).setTitle("Only title").build(),
            InlineSuggestionUi.newContentBuilder(pi).setTitle("Vault").setEndIcon(icon).build(),
            InlineSuggestionUi.newContentBuilder(pi).setTitle("A very long provider title that should ellipsize rather than overflow")
                .setSubtitle("And a long subtitle too").setStartIcon(icon).build()
        )
        for (c in variants) {
            val v = Renderer.render(ctx, c.slice, style)
            assertNotNull(v)
            val chipH = Math.round(36f * density)
            v!!.measure(View.MeasureSpec.makeMeasureSpec(Math.round(220f * density), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(chipH, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, v.measuredWidth.coerceAtMost(Math.round(220 * density)), chipH)
            assertTrue("variant height", v.measuredHeight <= chipH)
            val title = findText(v, "A very long provider title that should ellipsize rather than overflow")
            if (title != null) {
                assertEquals(1, title.maxLines)
                assertTrue(title.ellipsize != null)
            }
        }
    }

    private fun attribution(): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun content(title: CharSequence?, subtitle: CharSequence?): InlineSuggestionUi.Content {
        val b = InlineSuggestionUi.newContentBuilder(attribution())
            .setStartIcon(Icon.createWithResource(ctx, android.R.drawable.ic_lock_lock))
        if (title != null) b.setTitle(title)
        if (subtitle != null) b.setSubtitle(subtitle)
        return b.build()
    }

    private fun findText(v: View, text: String): TextView? {
        if (v is TextView && v.text.toString() == text) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findText(v.getChildAt(i), text)?.let { return it }
        return null
    }
}
