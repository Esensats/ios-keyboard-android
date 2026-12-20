package org.iosclone.keyboard.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Icon
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.autofill.inline.Renderer
import androidx.autofill.inline.v1.InlineSuggestionUi
import org.iosclone.keyboard.autofill.ChipTokens
import org.iosclone.keyboard.autofill.InlineAutofillStyle
import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.i18n.I18n
import org.iosclone.keyboard.theme.ThemeColors
import org.iosclone.keyboard.view.InlineLayoutMode
import org.iosclone.keyboard.view.PasteChipView
import org.iosclone.keyboard.view.ProviderChipMetric
import org.iosclone.keyboard.view.StripGeometry
import org.iosclone.keyboard.view.StripLayout
import org.iosclone.keyboard.view.StripLayoutInput
import org.iosclone.keyboard.view.SuggestionStripView
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Real public Renderer.render fixtures + host PasteChipView / SuggestionStripView scenes.
 * When AUTOFILL_SHOTS_DIR is set, writes review PNGs there (never committed binaries).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class InlineAutofillShotsTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val density get() = activity.resources.displayMetrics.density

    @After fun resetI18n() { I18n.load(activity, "en") }

    private fun providerView(title: String, subtitle: String, dark: Boolean, rtl: Boolean, widthPx: Int, scale: Float = 1f): View {
        val tokens = ChipTokens.forTheme(if (dark) ThemeColors.Dark else ThemeColors.Light)
        val style = InlineAutofillStyle.buildStyleBundle(activity, tokens, density, scale, rtl, dark)
        val pi = PendingIntent.getActivity(activity, 0, Intent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val content = InlineSuggestionUi.newContentBuilder(pi)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setStartIcon(Icon.createWithResource(activity, android.R.drawable.ic_lock_lock))
            .build()
        val v = Renderer.render(activity, content.slice, style)!!
        val h = Math.round(36f * density)
        v.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, widthPx, h)
        return v
    }

    private fun scene(
        widthDp: Int, dark: Boolean, rtl: Boolean, label: String,
        pasteKind: ClipKind?, pastePreview: String?,
        providers: List<Pair<String, Pair<String, String>>>, pinnedIndex: Int? = null,
        showTools: Boolean = false, showEar: Boolean = false, fontScale: Float = 1f
    ): Bitmap {
        val theme = if (dark) ThemeColors.Dark else ThemeColors.Light
        val width = Math.round(widthDp * density)
        val stripH = StripGeometry.px(46f, density)
        val host = FrameLayout(activity)
        val strip = SuggestionStripView(activity).apply {
            applyTheme(theme)
            showOrb = true
            showClipboardButton = true
            showToolsButton = showTools
            incognito = showEar
            layoutParams = FrameLayout.LayoutParams(width, stripH)
        }
        val chip = PasteChipView(activity).apply {
            applyTheme(theme)
            layoutParams = FrameLayout.LayoutParams(0, stripH)
        }
        host.addView(strip)
        host.addView(chip)
        if (pasteKind != null) {
            chip.setRtl(rtl)
            chip.setOffer(pasteKind, if (pasteKind == ClipKind.ORDINARY) pastePreview else null)
        }
        val providerWidths = providers.indices.map { idx ->
            when {
                idx == pinnedIndex -> Math.round(150f * density)
                providers.size == 1 -> Math.round(210f * density)
                else -> Math.round(160f * density)
            }
        }
        val chipViews = providers.mapIndexed { idx, p ->
            providerView(p.second.first, p.second.second, dark, rtl, providerWidths[idx], fontScale)
        }
        val pasteWidths = if (pasteKind != null) chip.naturalWidths() else emptyMap()
        val plan = StripLayout.compute(StripLayoutInput(
            widthPx = width, density = density, rtl = rtl,
            configuredOrb = true, configuredClipboard = true, configuredTools = showTools, incognito = showEar,
            chips = providers.mapIndexed { i, _ -> ProviderChipMetric(providerWidths[i], i == pinnedIndex) },
            inlinePending = false, reserveProviderPx = Math.round(96f * density),
            pasteKind = pasteKind, pasteNaturalWidths = pasteWidths
        ))
        strip.setRenderedAccessories(plan.showOrb, plan.showClipboard, plan.showTools)
        val pasteOnly = pasteKind != null && plan.pasteMode != null && plan.pasteWidthPx > 0 && !plan.inlineActive
        strip.inlineMode = plan.inlineActive
        strip.pasteOnlyMode = pasteOnly
        if (pasteKind != null && plan.pasteMode != null && plan.pasteWidthPx > 0) {
            chip.setDisplayMode(plan.pasteMode!!, plan.pasteWidthPx, stripH)
            chip.layoutParams = FrameLayout.LayoutParams(plan.pasteWidthPx, stripH).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
                leftMargin = plan.pasteLeftPx
            }
            chip.setShown(true)
        } else chip.setShown(false)
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(stripH, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, width, stripH)
        val bmp = Bitmap.createBitmap(width, stripH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // Opaque keyboard-strip backdrop for review.
        c.drawColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFE3E5EA.toInt())
        host.draw(c)
        if (chipViews.isNotEmpty()) {
            val chipH = Math.round(36f * density)
            val top = (stripH - chipH) / 2f
            val laneL = plan.scrollLaneLeftPx
            val laneR = plan.scrollLaneRightPx
            c.save()
            c.clipRect(laneL.toFloat(), 0f, laneR.toFloat(), stripH.toFloat())
            val gap = Math.round(6f * density)
            val scrollMetrics = plan.scrollIndices.mapNotNull { idx ->
                chipViews.getOrNull(idx)?.let { idx to providerWidths[idx] }
            }
            val total = scrollMetrics.sumOf { it.second } + gap * (scrollMetrics.size - 1).coerceAtLeast(0)
            if (plan.centerSingle) {
                var x = laneL + (laneR - laneL - total) / 2
                for ((idx, w) in scrollMetrics) {
                    val v = chipViews[idx]
                    c.save(); c.translate(x.toFloat(), top); v.draw(c); c.restore()
                    x += w + gap
                }
            } else if (rtl) {
                // Logical start is the right edge. Overlapping rows keep the first chip at
                // the right-hand scroll range (right edge), then lay following chips left.
                var right = laneR
                for ((idx, w) in scrollMetrics) {
                    val v = chipViews[idx]
                    c.save(); c.translate((right - w).toFloat(), top); v.draw(c); c.restore()
                    right -= w + gap
                }
            } else {
                var x = laneL
                for ((idx, w) in scrollMetrics) {
                    val v = chipViews[idx]
                    c.save(); c.translate(x.toFloat(), top); v.draw(c); c.restore()
                    x += w + gap
                }
            }
            c.restore()
            if (plan.inlineMode == InlineLayoutMode.PINNED_TRAILING && plan.pinnedIndices.isNotEmpty()) {
                val idx = plan.pinnedIndices.first()
                val v = chipViews.getOrNull(idx)
                if (v != null) {
                    c.save()
                    c.clipRect(plan.pinnedLeftPx.toFloat(), 0f, (plan.pinnedLeftPx + plan.pinnedWidthPx).toFloat(), stripH.toFloat())
                    c.translate(plan.pinnedLeftPx.toFloat(), top)
                    v.draw(c)
                    c.restore()
                }
            }
        }
        val dir = System.getenv("AUTOFILL_SHOTS_DIR")
        if (!dir.isNullOrBlank()) {
            val out = File(dir).apply { mkdirs() }
            FileOutputStream(File(out, "preview_${label}.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue(bmp.width > 0 && bmp.height > 0)
        return bmp
    }

    @Test fun previewFixturesLightDark320_360_393RtlCompactPinnedPaste() {
        for (w in listOf(320, 360, 393)) {
            for (dark in listOf(false, true)) {
                val tag = "${if (dark) "dark" else "light"}_${w}dp"
                scene(w, dark, false, "${tag}_ordinary_paste", ClipKind.ORDINARY, "Meet at 7 near the station",
                    emptyList())
                scene(w, dark, false, "${tag}_paste_provider", ClipKind.ORDINARY, "Meet at 7 near the station",
                    listOf("a" to ("user@example.test" to "Example Vault")))
                scene(w, dark, false, "${tag}_single_provider", null, null,
                    listOf("a" to ("Example Vault" to "Vault is locked")))
            }
        }
        // Redacted paste, code paste, tools+eye compact, pinned trailing, RTL Arabic, font scales.
        scene(320, false, false, "light_320dp_redacted_paste", ClipKind.REDACTED, null, emptyList(), showTools = true, showEar = true)
        scene(320, true, false, "dark_320dp_code_paste", ClipKind.CODE, null, emptyList(), showTools = true, showEar = true)
        scene(360, false, false, "light_360dp_paste_icon_tools_eye", ClipKind.CODE, null,
            listOf("a" to ("user@example.test" to "Example Vault")), showTools = true, showEar = true)
        scene(393, false, false, "light_393dp_pinned_trailing", null, null,
            listOf("a" to ("user@example.test" to "Example Vault"), "b" to ("Example Vault" to "Vault is locked")), pinnedIndex = 1)
        I18n.load(activity, "ar")
        scene(393, true, true, "dark_393dp_rtl_arabic", ClipKind.ORDINARY, "نص تجريبي",
            listOf("a" to ("user@example.test" to "مثال")))
        I18n.load(activity, "en")
        scene(393, false, false, "light_393dp_font200", null, null,
            listOf("a" to ("Example Vault" to "Vault is locked")), fontScale = 2f)
        scene(320, true, false, "dark_320dp_font130_paste", ClipKind.ORDINARY, "A longer clipboard preview text to degrade",
            listOf("a" to ("user@example.test" to "Example Vault")), fontScale = 1.3f)
    }
}
