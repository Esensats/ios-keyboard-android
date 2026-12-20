package org.iosclone.keyboard.autofill

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlineContentView
import androidx.annotation.RequiresApi
import org.iosclone.keyboard.theme.ThemeColors
import org.iosclone.keyboard.view.InlineAutofillBar
import org.iosclone.keyboard.view.StripGeometry
import java.util.function.Consumer

/**
 * Single API 30+ boundary for inline autofill framework/AndroidX calls. Only loaded when
 * a request/response/clip/z-order operation runs on API 30+; lower APIs never touch it.
 */
@RequiresApi(Build.VERSION_CODES.R)
object InlineAutofillPlatform {
    fun buildRequest(
        context: Context,
        theme: ThemeColors,
        stripWidthPx: Int,
        rtl: Boolean,
        uiExtras: android.os.Bundle?,
        fontScale: Float,
        density: Float,
        touchExplorationEnabled: Boolean
    ): InlineSuggestionsRequest? = InlineAutofillStyle.buildRequest(
        context, theme, stripWidthPx, rtl, uiExtras, fontScale, density, touchExplorationEnabled
    )

    fun responseToSlots(
        context: Context,
        response: InlineSuggestionsResponse?,
        chipHeightPx: Int
    ): List<InlineAutofillBar.BarSlot> {
        val list = try { response?.inlineSuggestions } catch (_: Throwable) { null } ?: return emptyList()
        val out = ArrayList<InlineAutofillBar.BarSlot>(minOf(list.size, StripGeometry.RENDERED_SUGGESTION_CAP))
        for (suggestion in list.take(StripGeometry.RENDERED_SUGGESTION_CAP)) {
            out += suggestionToSlot(context, suggestion, chipHeightPx)
        }
        return out
    }

    private fun suggestionToSlot(context: Context, suggestion: InlineSuggestion, chipHeightPx: Int): InlineAutofillBar.BarSlot {
        var pinned = false
        var minW = 0; var maxW = 0; var minH = 0; var maxH = 0
        try {
            val info = suggestion.info
            if (info != null) {
                pinned = info.isPinned
                val spec = info.inlinePresentationSpec
                if (spec != null) {
                    minW = spec.minSize.width; minH = spec.minSize.height
                    maxW = spec.maxSize.width; maxH = spec.maxSize.height
                }
            }
        } catch (_: Throwable) {}
        return InlineAutofillBar.BarSlot(
            pinned = pinned,
            minWidthPx = minW,
            maxWidthPx = maxW,
            minHeightPx = minH,
            maxHeightPx = maxH,
            inflate = { callback ->
                try {
                    suggestion.inflate(
                        context,
                        Size(ViewGroup.LayoutParams.WRAP_CONTENT, chipHeightPx),
                        context.mainExecutor,
                        Consumer { view: InlineContentView? -> callback(view) }
                    )
                } catch (_: IllegalArgumentException) {
                    callback(null)
                } catch (_: IllegalStateException) {
                    callback(null)
                } catch (_: Throwable) {
                    callback(null)
                }
            }
        )
    }

    fun applyClip(view: View, rect: Rect) {
        if (view is InlineContentView) {
            try { view.setClipBounds(rect) } catch (_: Throwable) {}
        }
    }

    fun setZOrder(view: View, onTop: Boolean) {
        if (view is InlineContentView) {
            try { view.setZOrderedOnTop(onTop) } catch (_: Throwable) {}
        }
    }
}
