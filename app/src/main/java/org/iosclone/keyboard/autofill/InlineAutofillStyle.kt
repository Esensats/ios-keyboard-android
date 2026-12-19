package org.iosclone.keyboard.autofill

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.util.Size
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.ImageView
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import org.iosclone.keyboard.R
import org.iosclone.keyboard.theme.ThemeColors
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure request/style builder for Android 11+ inline autofill (V1 only).
 * All platform/AndroidX calls here are used only on API 30+ by [InlineAutofillPlatform].
 */
@RequiresApi(Build.VERSION_CODES.R)
object InlineAutofillStyle {
    const val INLINE_UI_VERSION_1 = UiVersions.INLINE_UI_VERSION_1
    const val MAX_SUGGESTIONS = 5
    const val SPEC_COUNT = 3
    const val MIN_CHIP_WIDTH_DP = 48f
    const val MAX_CHIP_WIDTH_DP = 280f
    const val CHIP_HEIGHT_DP = 36f
    const val MAX_FONT_SCALE = 1.3f

    fun maxChipWidthPx(stripWidthPx: Int, density: Float): Int {
        val minW = (MIN_CHIP_WIDTH_DP * density).roundToInt()
        val sixtyEight = floor(0.68f * stripWidthPx).toInt()
        val capped = min((MAX_CHIP_WIDTH_DP * density).roundToInt(), sixtyEight.coerceAtLeast((120f * density).roundToInt()))
        return max(minW, capped)
    }

    fun textPx(baseDp: Float, density: Float, fontScale: Float, chipHeightPx: Int): Float {
        val scale = fontScale.coerceIn(1f, MAX_FONT_SCALE)
        var px = baseDp * density * scale
        val probe = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px }
        val fm = probe.fontMetrics
        val maxHeight = chipHeightPx * 0.72f
        val h = fm.descent - fm.ascent
        if (h > maxHeight && h > 0f) {
            px *= maxHeight / h
        }
        return px
    }

    fun buildStyleBundle(
        context: Context,
        tokens: ChipTokens,
        density: Float,
        fontScale: Float,
        rtl: Boolean,
        isDark: Boolean
    ): Bundle {
        val chipHeightPx = (CHIP_HEIGHT_DP * density).roundToInt()
        val padH = (12f * density).roundToInt()
        val padSingle = (14f * density).roundToInt()
        val iconMax = (18f * density).roundToInt()
        val singleIcon = (20f * density).roundToInt()
        val iconGap = (6f * density).roundToInt()
        val textMargin = (2f * density).roundToInt()

        val bgRes = if (isDark) R.drawable.autofill_chip_background_dark else R.drawable.autofill_chip_background_light
        val chipBg = Icon.createWithResource(context, bgRes).setTint(tokens.fill)

        val chipStyle = ViewStyle.Builder()
            .setBackground(chipBg)
            .setPadding(padH, 0, padH, 0)
            .setLayoutMargin(0, 0, 0, 0)
            .build()
        val singleChipStyle = ViewStyle.Builder()
            .setBackground(chipBg)
            .setPadding(padSingle, 0, padSingle, 0)
            .setLayoutMargin(0, 0, 0, 0)
            .build()
        val startIcon = ImageViewStyle.Builder()
            .setMaxWidth(iconMax)
            .setMaxHeight(iconMax)
            .setScaleType(ImageView.ScaleType.FIT_CENTER)
            .setLayoutMargin(0, 0, iconGap, 0)
            .build()
        val singleIconStyle = ImageViewStyle.Builder()
            .setMaxWidth(singleIcon)
            .setMaxHeight(singleIcon)
            .setScaleType(ImageView.ScaleType.FIT_CENTER)
            .setLayoutMargin(0, 0, 0, 0)
            .build()
        val endIcon = ImageViewStyle.Builder()
            .setMaxWidth(iconMax)
            .setMaxHeight(iconMax)
            .setScaleType(ImageView.ScaleType.FIT_CENTER)
            .setLayoutMargin(iconGap, 0, 0, 0)
            .build()
        val title = TextViewStyle.Builder()
            .setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx(15f, density, fontScale, chipHeightPx))
            .setTextColor(tokens.title)
            .setTypeface("sans-serif-medium", Typeface.NORMAL)
            .setLayoutMargin(textMargin, 0, textMargin, 0)
            .build()
        val subtitle = TextViewStyle.Builder()
            .setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx(13f, density, fontScale, chipHeightPx))
            .setTextColor(tokens.subtitle)
            .setTypeface("sans-serif", Typeface.NORMAL)
            .setLayoutMargin(textMargin, 0, textMargin, 0)
            .build()

        val style = InlineSuggestionUi.newStyleBuilder()
            .setLayoutDirection(if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
            .setChipStyle(chipStyle)
            .setSingleIconChipStyle(singleChipStyle)
            .setStartIconStyle(startIcon)
            .setSingleIconChipIconStyle(singleIconStyle)
            .setEndIconStyle(endIcon)
            .setTitleStyle(title)
            .setSubtitleStyle(subtitle)
            .build()
        return UiVersions.newStylesBuilder().addStyle(style).build()
    }

    fun buildRequest(
        context: Context,
        theme: ThemeColors,
        stripWidthPx: Int,
        rtl: Boolean,
        uiExtras: Bundle?,
        fontScale: Float,
        density: Float,
        touchExplorationEnabled: Boolean
    ): InlineSuggestionsRequest? {
        if (uiExtras == null) return null
        if (touchExplorationEnabled) return null
        val versions = UiVersions.getVersions(uiExtras)
        if (INLINE_UI_VERSION_1 !in versions) return null
        val chipPx = (CHIP_HEIGHT_DP * density).roundToInt()
        val minW = (MIN_CHIP_WIDTH_DP * density).roundToInt()
        val maxW = maxChipWidthPx(stripWidthPx, density)
        val tokens = ChipTokens.forTheme(theme)
        val styles = buildStyleBundle(context, tokens, density, fontScale, rtl, theme.isDark)
        val specs = List(SPEC_COUNT) {
            InlinePresentationSpec.Builder(
                Size(minW, chipPx),
                Size(maxW, chipPx)
            ).setStyle(styles).build()
        }
        return InlineSuggestionsRequest.Builder(specs)
            .setMaxSuggestionCount(MAX_SUGGESTIONS)
            .setSupportedLocales(LocaleList.getDefault())
            .build()
    }
}
