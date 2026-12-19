package org.iosclone.keyboard.settings.ui

import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.iosclone.keyboard.i18n.tr
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardLayoutFactory
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.layout.LayoutPresets
import org.iosclone.keyboard.service.LiquidGlassPanelDrawable
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.theme.AppearanceConfig
import org.iosclone.keyboard.theme.KeyboardTheme
import org.iosclone.keyboard.theme.ThemeEngine
import org.iosclone.keyboard.view.IOSKeyboardView

/**
 * Layout Editor (1.6.0): the real keyboard, live. Hold a letter and drag it onto another
 * to swap them, or pick a ready-made arrangement. Every change is saved and used by the
 * keyboard right away; Standard puts the iOS layout back.
 */
@Composable
fun LayoutEditorSheet(prefs: KeyboardPreferences, config: AppearanceConfig, onDone: () -> Unit) = CompactDialogText {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val text = if (dark) IOSDarkText else IOSLightText
    val sub = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary
    val languages = remember { prefs.enabledLanguages.filter { KeyboardLayoutFactory.isEditable(it) }.ifEmpty { listOf(LanguageLayout.QWERTY) } }
    var language by remember { mutableStateOf(prefs.activeLanguage.takeIf { it in languages } ?: languages.first()) }
    val variant = prefs.layoutVariant(language)
    var rows by remember(language) { mutableStateOf(prefs.customLetterRows(language)?.takeIf { KeyboardLayoutFactory.isValidArrangement(language, it, variant) }) }
    val presets = remember(language) { LayoutPresets.forLanguage(language) }
    fun save(newRows: List<String>?) {
        val standard = newRows == null || newRows == KeyboardLayoutFactory.baseLetterRows(language, variant)
        rows = if (standard) null else newRows
        prefs.setCustomLetterRows(language, rows)
    }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val appear by animateFloatAsState(if (shown) 1f else 0f, tween(240), label = "editor")
    val theme = ThemeEngine.finish(ThemeEngine.apply(KeyboardTheme(context).resolveBase(prefs.themeMode), config), config, prefs.blueAccents)

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f * appear))
            .tapOutsideToClose { onDone() }
    ) {
        Column(
            Modifier.align(Alignment.BottomCenter).systemBarsPadding()
                .padding(12.dp).widthIn(max = 480.dp).fillMaxWidth()
                .alpha(appear)
                .clip(RoundedCornerShape(28.dp))
                .background(glassCard(dark).copy(alpha = if (dark) 0.98f else 0.985f))
                .border(0.8.dp, glassEdge(dark), RoundedCornerShape(28.dp))
                .keepTapsInside()
                .padding(vertical = 20.dp)
        ) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(tr("Layout Editor"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = text)
                Spacer(Modifier.height(4.dp))
                Text(tr("Hold a key and drag it onto another to swap them. Changes are used right away."), fontSize = 14.sp, color = sub)
            }
            if (languages.size > 1) {
                Spacer(Modifier.height(12.dp))
                ChipRow(languages.map { it.shortName }, languages.indexOf(language)) { language = languages[it] }
            }
            Spacer(Modifier.height(14.dp))
            // The real keyboard, live; drag letters on it.
            AndroidView(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(24.dp)).testTag("layoutPreview"),
                factory = { ctx ->
                    val panel = LiquidGlassPanelDrawable(ctx.resources.displayMetrics.density)
                    FrameLayout(ctx).apply {
                        background = panel; tag = panel
                        addView(IOSKeyboardView(ctx).apply { previewMode = true; preferences = prefs },
                            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                    }
                },
                update = { frame ->
                    val panel = frame.tag as LiquidGlassPanelDrawable
                    panel.fillColor = theme.keyboardBackground; panel.highlightColor = theme.panelHighlight
                    val kv = frame.getChildAt(0) as IOSKeyboardView
                    kv.applyTheme(theme)
                    kv.appearance = config
                    val current = rows
                    kv.layout = KeyboardLayoutFactory.createLayout(language, KeyboardMode.LOWERCASE,
                        showNumberRow = prefs.showNumberRow, showCommaKey = prefs.showCommaKey, showPeriodKey = prefs.showPeriodKey,
                        customRows = current, variant = variant).apply { barLeftKey = KeyType.EMOJI; barShowsMic = prefs.dictationEnabled }
                    kv.onKeySwap = { a, b ->
                        val base = current ?: KeyboardLayoutFactory.baseLetterRows(language, variant)
                        val ca = a.label.lowercase().firstOrNull(); val cb = b.label.lowercase().firstOrNull()
                        if (ca != null && cb != null) save(LayoutPresets.swap(base, ca, cb))
                    }
                    kv.requestLayout(); kv.invalidate()
                }
            )
            Spacer(Modifier.height(14.dp))
            Text(org.iosclone.keyboard.i18n.I18n.upper(tr("Ready-Made Layouts")), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = sub,
                modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(6.dp))
            val selected = presets.indexOfFirst { it.rows == rows }.let { if (it < 0 && rows != null) -1 else it.coerceAtLeast(0) }
            ChipRow(presets.map { if (it.rows == null) tr("Standard") else it.name } + if (selected == -1) listOf(tr("Custom")) else emptyList(),
                if (selected == -1) presets.size else selected) { i -> if (i < presets.size) save(presets[i].rows) }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassCapsuleButton("Reset", { save(null) }, Modifier.weight(1f))
                GlassCapsuleButton("Done", onDone, Modifier.weight(1f), prominent = true)
            }
        }
    }
}

/** A row of glass capsules; [selected] is filled. */
@Composable
private fun ChipRow(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    val dark = isSystemInDarkTheme()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (on) (if (dark) Color(0xFFF2F2F7) else Color(0xFF1C1C1E)) else glassCapsule(dark))
                    .border(0.6.dp, if (on) Color.Transparent else glassEdge(dark).copy(alpha = if (dark) 0.14f else 0.8f), RoundedCornerShape(50))
                    .testTag("chip_$label")
                    .clickable { onPick(i) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    color = if (on) (if (dark) Color(0xFF1C1C1E) else Color.White) else (if (dark) IOSDarkText else IOSLightText))
            }
        }
    }
}
