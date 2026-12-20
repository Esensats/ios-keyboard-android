package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.autofill.inline.Renderer
import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.i18n.I18n
import org.iosclone.keyboard.i18n.tr
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.service.IOSInputMethodService
import org.iosclone.keyboard.view.InlineAutofillBar
import org.iosclone.keyboard.view.PasteChipMode
import org.iosclone.keyboard.view.PasteChipView
import org.iosclone.keyboard.view.StripGeometry
import org.iosclone.keyboard.view.SuggestionStripView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** One real PasteChipView all APIs, hit target, accessibility label, swipe forwarding, blockers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PasteChipAccessibilityTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var rec: RecordingInputConnection? = null

    @After fun resetI18nAndAccessibility() {
        I18n.load(app, "en")
        try { shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(false) } catch (_: Throwable) {}
    }

    private fun harness(configure: org.iosclone.keyboard.settings.KeyboardPreferences.() -> Unit = {}): TypingHarness {
        val h = TypingHarness(
            configure = { clipboardAutoSuggest = true; clipboardHistoryEnabled = true; configure() },
            wrapIc = { base -> RecordingInputConnection(base).also { rec = it } }
        )
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        return h
    }

    private fun helper(h: TypingHarness): ClipboardManagerHelper {
        val f = IOSInputMethodService::class.java.getDeclaredField("clipboardHelper").apply { isAccessible = true }
        return f.get(h.service) as ClipboardManagerHelper
    }

    private fun setTimestamp(d: ClipDescription, ts: Long) {
        try { ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(d, ts) }
        catch (_: Exception) { ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }.setLong(d, ts) }
    }

    private fun putClip(h: TypingHarness, text: String, code: Boolean = false, ts: Long = System.currentTimeMillis() - 1000) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("t", text)
        cm.setPrimaryClip(clip)
        setTimestamp(cm.primaryClipDescription!!, ts)
        helper(h).onClipboardChangedForTest()
        h.idle(120); h.settle()
    }

    private fun submitFakeInlineChip(h: TypingHarness, widthDp: Int = 120): View {
        val bar = h.service.inlineBarForTest()!!
        val dm = app.resources.displayMetrics.density
        val chipH = Math.round(36f * dm)
        val view = View(app).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(Math.round(widthDp * dm), chipH)
        }
        bar.submitResponse(listOf(InlineAutofillBar.BarSlot(
            pinned = false,
            minWidthPx = Math.round(48f * dm), maxWidthPx = bar.maxChipWidthPx,
            minHeightPx = chipH, maxHeightPx = chipH,
            inflate = { cb -> cb(view) }
        )))
        h.idle(100); h.settle()
        return view
    }

    private fun findPasteChip(v: View): PasteChipView? {
        if (v is PasteChipView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findPasteChip(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun findStripView(v: View): SuggestionStripView? {
        if (v is SuggestionStripView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findStripView(v.getChildAt(i))?.let { return it }
        return null
    }

    @Test fun oneRealPasteChipViewDirectChildOfStripHostAllModes() {
        val h = harness()
        val host = h.service.stripHostForTest()!!
        val strip = h.strip
        val chip = h.pasteChip
        assertTrue(strip.parent === host)
        assertTrue(chip.parent === host)
        val bar = h.service.inlineBarForTest()
        assertNotNull("API 30+ inline bar present", bar)
        assertTrue(bar!!.parent === host)
        // Ordinary strip with no offer: chip is GONE with no accessible label or click.
        assertEquals(View.GONE, chip.visibility)
        assertNull(chip.contentDescription)
        assertFalse(chip.isClickable)
        assertTrue(host.findViewWithTag<View>("paste") == null)
    }

    @Test fun ordinaryOfferIsCenteredIntrinsicPillWithFull46dpHitTarget() {
        val h = harness()
        putClip(h, "short note")
        val chip = h.pasteChip
        assertEquals(View.VISIBLE, chip.visibility)
        assertTrue(chip.hasOfferForTest())
        val dm = app.resources.displayMetrics.density
        val height46 = Math.round(46f * dm)
        assertEquals(height46, chip.height)
        assertEquals(height46, chip.layoutParams.height)
        val width = h.root.width
        val pad = Math.round(6f * dm)
        val orb = if (h.prefs.writingToolsEnabled) Math.round(44f * dm) else 0
        val clip = if (h.prefs.showClipboardButton) Math.round(44f * dm) else 0
        val tools = if (h.prefs.toolsButtonInBar) Math.round(36f * dm) else 0
        val eye = if (h.service.isIncognito()) Math.round(28f * dm) else 0
        val cL = pad + orb + eye
        val cR = width - pad - clip - tools
        val center = (cL + cR) / 2
        assertTrue("chip centered: ${chip.left}+${chip.width / 2} vs $center",
            kotlin.math.abs(chip.left + chip.width / 2 - center) <= 2)
        assertTrue("chip stays clear of start controls", chip.left >= cL)
        assertTrue("chip stays clear of end controls", chip.left + chip.width <= cR)
        assertEquals(PasteChipMode.PREVIEW, chip.modeForTest())
        assertTrue(chip.displayedLabelForTest().startsWith("Paste"))
        assertTrue(chip.displayedLabelForTest().contains("short note"))
        assertTrue("single space before preview quote", chip.displayedLabelForTest().startsWith("Paste \u201C\u2068short note"))
        assertFalse("no double space before preview quote", chip.displayedLabelForTest().startsWith("Paste  "))
        // Accessible label never includes preview content.
        assertEquals(tr("Paste"), chip.contentDescription)
        assertFalse(chip.contentDescription.toString().contains("short note"))
        // Tapping near the top of the 46dp row still hits the pill (full row hit target).
        val before = rec!!.commits.size
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, chip.width / 2f, 1f, 0))
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, chip.width / 2f, 1f, 0))
        h.idle(50)
        assertEquals(before + 1, rec!!.commits.size)
        assertEquals("short note", h.text)
    }

    @Test fun labelsDegradeByWidthAndKeepLocalizedAccessibleActionForCode() {
        val chip = PasteChipView(app)
        chip.applyTheme(org.iosclone.keyboard.theme.ThemeColors.Light)
        chip.setOffer(ClipKind.CODE, null)
        chip.setShown(true)
        assertEquals(tr("Paste code"), chip.contentDescription)
        assertNull("code never carries preview", chip.previewForTest())
        chip.setDisplayMode(PasteChipMode.ICON, Math.round(48 * app.resources.displayMetrics.density), Math.round(46 * app.resources.displayMetrics.density))
        assertEquals("", chip.displayedLabelForTest())
        assertEquals("icon-only keeps full action label", tr("Paste code"), chip.contentDescription)

        chip.setOffer(ClipKind.ORDINARY, "very long clipboard preview text")
        chip.setDisplayMode(PasteChipMode.ICON, Math.round(48 * app.resources.displayMetrics.density), Math.round(46 * app.resources.displayMetrics.density))
        assertEquals("ordinary icon keeps Paste action", tr("Paste"), chip.contentDescription)

        I18n.load(app, "fr")
        chip.setOffer(ClipKind.CODE, null)
        chip.setDisplayMode(PasteChipMode.FULL_LABEL, Math.round(120 * app.resources.displayMetrics.density), Math.round(46 * app.resources.displayMetrics.density))
        assertEquals(tr("Paste code"), chip.contentDescription)
        assertTrue(I18n.current == "fr")
        assertEquals("Coller le code", chip.contentDescription)
        chip.setOffer(ClipKind.ORDINARY, "bonjour")
        assertEquals("Coller", chip.contentDescription)
        assertFalse(chip.contentDescription.toString().contains("bonjour"))
    }

    @Test fun hiddenChipClearsDescriptionClickAndPressedState() {
        val h = harness()
        putClip(h, "visible then hidden")
        val chip = h.pasteChip
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10f, 10f, 0))
        assertTrue(chip.isPressed)
        // Accent bar modal blocker hides paste and clears accessibility/hit state.
        h.service.onAccentBar(listOf("a", "b"), 0); h.idle(100); h.settle()
        assertFalse("pressed reset on hide", chip.isPressed)
        assertEquals(View.GONE, chip.visibility)
        assertNull(chip.contentDescription)
        assertFalse(chip.isClickable)
        assertFalse(chip.isFocusable)
        assertFalse(chip.hasOfferForTest())
        // Blocker clears: the same unexpired offer returns.
        h.service.onAccentBar(null, -1); h.idle(100); h.settle()
        assertEquals(View.VISIBLE, chip.visibility)
        assertEquals(tr("Paste"), chip.contentDescription)
        assertTrue(chip.isClickable)
        // Explicit clear removes the offer synchronously.
        helper(h).consume((helper(h).snapshot() as org.iosclone.keyboard.clipboard.ClipState.Offer).identity)
        h.idle(50); h.settle()
        assertEquals(View.GONE, chip.visibility)
        assertNull(chip.contentDescription)
        assertFalse(chip.isClickable)
    }

    @Test fun swipeStartingOnPillForwardsToStripUndoRedoWhenInlineInactive() {
        val h = harness { swipeUndoRedo = true }
        h.reportSelectionChanges()
        h.forceCase = true
        h.tapType("good morning "); h.idle(150)
        putClip(h, "recent clip")
        val typed = h.text
        val chip = h.pasteChip
        assertTrue(chip.hasOfferForTest())
        val d = app.resources.displayMetrics.density
        val y = chip.height / 2f; val x0 = chip.width / 2f
        var t = 0L
        fun e(a: Int, x: Float) { chip.dispatchTouchEvent(MotionEvent.obtain(0, t, a, x, y, 0)); t += 16; h.idle(16) }
        e(MotionEvent.ACTION_DOWN, x0)
        for (i in 1..8) e(MotionEvent.ACTION_MOVE, x0 - 120f * d * i / 8)
        e(MotionEvent.ACTION_UP, x0 - 120f * d)
        h.idle(120)
        assertTrue("swipe on pill did not paste", rec!!.commits.none { it == "recent clip" })
        assertTrue("swipe on pill undid a word: '$typed' -> '${h.text}'", h.text.length < typed.length)
        // Redo with a right swipe.
        val undone = h.text
        t = 0
        e(MotionEvent.ACTION_DOWN, x0)
        for (i in 1..8) e(MotionEvent.ACTION_MOVE, x0 + 120f * d * i / 8)
        e(MotionEvent.ACTION_UP, x0 + 120f * d)
        h.idle(120)
        assertEquals("right swipe redoes the word", typed, h.text)
    }

    @Test fun touchExplorationRetiresActiveChipsAndDeclinesInlineRequest() {
        val h = harness()
        // Put an inline chip in the bar directly (UI-level retirement test).
        val bar = h.service.inlineBarForTest()!!
        val dm = app.resources.displayMetrics.density
        val chipH = Math.round(36f * dm)
        val view = View(app).apply { layoutParams = android.view.ViewGroup.LayoutParams(Math.round(120 * dm), chipH) }
        bar.submitResponse(listOf(InlineAutofillBar.BarSlot(
            pinned = false,
            minWidthPx = Math.round(48f * dm), maxWidthPx = bar.maxChipWidthPx,
            minHeightPx = chipH, maxHeightPx = chipH,
            inflate = { cb -> cb(view) }
        )))
        h.idle(100); h.settle()
        assertTrue(bar.hasCommittedForTest())
        assertTrue(h.strip.inlineMode)
        assertNotNull("request works before touch exploration",
            h.service.onCreateInlineSuggestionsRequest(Renderer.getSupportedInlineUiVersionsAsBundle()))
        val am = app.getSystemService(AccessibilityManager::class.java)
        shadowOf(am).setTouchExplorationEnabled(true)
        assertNull("request declines when touch exploration enabled",
            h.service.onCreateInlineSuggestionsRequest(Renderer.getSupportedInlineUiVersionsAsBundle()))
        val f = IOSInputMethodService::class.java.getDeclaredField("touchExplorationListener").apply { isAccessible = true }
        val listener = f.get(h.service) as AccessibilityManager.TouchExplorationStateChangeListener
        listener.onTouchExplorationStateChanged(true)
        h.idle(100); h.settle()
        assertFalse("active chips retired immediately", bar.hasCommittedForTest())
        assertTrue("no stale displayed children", bar.displayedViewsForTest().isEmpty())
        assertFalse(h.strip.inlineMode)
    }

    @Test fun inlineOwnershipSuppressesPredictionsThenRestoresStrip() {
        val h = harness()
        h.service.onText("h", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onText("l", -1f, -1f); h.idle(100); h.settle()
        assertTrue(h.suggestions.any { it.isNotBlank() })
        val bar = h.service.inlineBarForTest()!!
        val dm = app.resources.displayMetrics.density
        val chipH = Math.round(36f * dm)
        val view = View(app).apply { layoutParams = android.view.ViewGroup.LayoutParams(Math.round(120 * dm), chipH) }
        bar.submitResponse(listOf(InlineAutofillBar.BarSlot(
            pinned = false, minWidthPx = Math.round(48f * dm), maxWidthPx = bar.maxChipWidthPx,
            minHeightPx = chipH, maxHeightPx = chipH, inflate = { cb -> cb(view) }
        )))
        h.idle(120); h.settle()
        assertTrue(h.strip.inlineMode)
        assertNotNull("provider chip displayed in host", view.parent)
        bar.clearAll(); h.idle(120); h.settle()
        assertFalse(h.strip.inlineMode)
        assertTrue("predictions restored after inline clears", h.suggestions.any { it.isNotBlank() })
    }
    @Test fun programmaticAndAccessibilityClicksPasteOrdinaryAndRedacted() {
        val h = harness()
        val r = rec!!
        putClip(h, "access click")
        assertEquals(tr("Paste"), h.pasteChip.contentDescription)
        assertTrue("performClick on visible chip succeeds", h.pasteChip.performClick())
        h.idle(80)
        assertEquals(listOf("access click"), r.commits)
        assertEquals("access click", h.text)
        assertFalse(h.service.hasQuickPasteOfferForTest())

        // TalkBack / accessibility ACTION_CLICK on a redacted offer dispatches editor Paste only.
        val cm = app.getSystemService(android.content.ClipboardManager::class.java)
        val marked = ClipData.newPlainText("t", "marked-private-click")
        marked.description.extras = android.os.PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        cm.setPrimaryClip(marked)
        setTimestamp(cm.primaryClipDescription!!, System.currentTimeMillis() - 500)
        helper(h).onClipboardChangedForTest(); h.idle(120); h.settle()
        assertTrue(h.service.quickPasteRedactedForTest())
        r.commits.clear(); r.actions.clear()
        assertTrue("ACTION_CLICK succeeds", h.pasteChip.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        h.idle(80)
        assertEquals(listOf(android.R.id.paste), r.actions)
        assertTrue(r.commits.isEmpty())

        // Hidden-but-bound chip cannot be clicked programmatically or by accessibility.
        putClip(h, "hidden click target", ts = System.currentTimeMillis() - 400)
        val before = r.commits.size
        h.service.onAccentBar(listOf("a", "b"), 0); h.idle(100); h.settle()
        assertFalse(h.pasteChip.hasOfferForTest())
        assertFalse("hidden chip performClick refused", h.pasteChip.performClick())
        h.pasteChip.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        h.idle(50)
        assertEquals(before, r.commits.size)
    }

    @Test fun repeatedInlineSyncKeepsPasteChipStylesAndBackgroundStable() {
        val h = harness()
        putClip(h, "quick copy")
        val chip = h.pasteChip
        h.idle(80); h.settle()
        assertTrue("paste pill shown", chip.hasOfferForTest())
        val style = chip.styleRebuildCountForTest()
        val background = chip.backgroundRebuildCountForTest()
        repeat(10) { h.service.inlineSyncForTest() }
        h.idle(60); h.settle()
        assertEquals("identical sync does not rebuild chip styles", style, chip.styleRebuildCountForTest())
        assertEquals("identical sync does not rebuild chip background", background, chip.backgroundRebuildCountForTest())
        h.service.onText("a", -1f, -1f); h.idle(60); h.service.onDelete()
        h.idle(140); h.settle()
        assertEquals("typing sync does not rebuild chip styles", style, chip.styleRebuildCountForTest())
        assertEquals("typing sync does not rebuild chip background", background, chip.backgroundRebuildCountForTest())
        assertTrue("offer returns after delete", chip.hasOfferForTest())
        chip.applyTheme(org.iosclone.keyboard.theme.ThemeColors.Dark)
        val darkBg = chip.backgroundRebuildCountForTest()
        assertEquals("new theme rebuilds background once", background + 1, darkBg)
        chip.applyTheme(org.iosclone.keyboard.theme.ThemeColors.Dark)
        assertEquals("same theme again is a no-op", darkBg, chip.backgroundRebuildCountForTest())
    }

    @Test fun typingHidesPasteAndShowsPredictionsThenFinishingOrDeletingRestoresPaste() {
        val h = harness()
        putClip(h, "quick copy")
        assertTrue("paste pill shown", h.pasteChip.hasOfferForTest())
        assertTrue("paste owns centre lane", h.strip.pasteOnlyMode)
        h.service.onText("h", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onText("l", -1f, -1f)
        h.idle(120); h.settle()
        assertFalse("paste hides while typing a word", h.pasteChip.hasOfferForTest())
        assertFalse("predictions lane restored", h.strip.pasteOnlyMode)
        assertTrue("suggestions visible while typing", h.suggestions.any { it.isNotBlank() })
        // Finishing the word brings the fresh offer back cleanly in paste-only mode.
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(150); h.settle()
        assertTrue("paste returns after finishing word", h.pasteChip.hasOfferForTest())
        assertTrue("paste-only mode again", h.strip.pasteOnlyMode)
        // Deleting a typed word to empty also brings the pill back.
        h.service.onText("a", -1f, -1f); h.idle(80); h.settle()
        assertFalse(h.pasteChip.hasOfferForTest())
        h.service.onDelete(); h.idle(120); h.settle()
        assertTrue("paste returns when delete empties the word buffer", h.pasteChip.hasOfferForTest())
        assertTrue(h.strip.pasteOnlyMode)
    }

    @Test fun recreatedInputViewPlansPasteFromBoundOfferAndKeepsAccessories() {
        val h = harness()
        putClip(h, "short note")
        val oldChip = h.pasteChip
        assertTrue(oldChip.hasOfferForTest())
        val newRoot = h.service.onCreateInputView()
        val dm = app.resources.displayMetrics.density
        val w = Math.round(app.resources.configuration.screenWidthDp * dm).coerceAtLeast(300)
        newRoot.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        newRoot.layout(0, 0, w, newRoot.measuredHeight)
        h.idle(120)
        h.service.inlineSyncForTest(); h.idle(60)
        val newChip = findPasteChip(newRoot)!!
        val newStrip = findStripView(newRoot)!!
        assertEquals(View.VISIBLE, newChip.visibility)
        assertTrue(newChip.hasOfferForTest())
        assertEquals("new view plans preview without stale empty widths", PasteChipMode.PREVIEW, newChip.modeForTest())
        val (orb, clip, tools) = newStrip.renderedAccessoriesForTest()
        assertTrue("orb kept on recreated view", orb)
        assertTrue("clipboard kept on recreated view", clip)
        assertEquals("tools stay configured off", false, tools)
        assertFalse("old chip cleared on host replacement", oldChip.hasOfferForTest())
    }

    @Test fun swipesAreDisabledWhileInlineOwnsLaneAndReturnAfterClear() {
        val h = harness { swipeUndoRedo = true }
        h.reportSelectionChanges()
        h.forceCase = true
        h.tapType("good morning "); h.idle(150)
        val typed = h.text
        putClip(h, "recent clip")
        submitFakeInlineChip(h)
        h.idle(100); h.settle()
        assertTrue("inline lane active", h.strip.inlineMode)
        val chip = h.pasteChip
        assertTrue(chip.hasOfferForTest())
        val d = app.resources.displayMetrics.density
        val y = chip.height / 2f; val x0 = chip.width / 2f
        var t = 0L
        fun swipeOnChip(dx: Float) {
            t = 0
            fun e(a: Int, x: Float) { chip.dispatchTouchEvent(android.view.MotionEvent.obtain(0, t, a, x, y, 0)); t += 16; h.idle(16) }
            e(android.view.MotionEvent.ACTION_DOWN, x0)
            for (i in 1..8) e(android.view.MotionEvent.ACTION_MOVE, x0 + dx * d * i / 8)
            e(android.view.MotionEvent.ACTION_UP, x0 + dx * d)
            h.idle(120)
        }
        swipeOnChip(-120f)
        assertEquals("swipe does not undo while inline owns lane", typed, h.text)
        val bar = h.service.inlineBarForTest()!!
        bar.clearAll(); h.idle(120); h.settle()
        assertFalse(h.strip.inlineMode)
        swipeOnChip(-120f)
        assertTrue("swipe works again after inline clears: '$typed' -> '${h.text}'", h.text.length < typed.length)
    }

    @Test fun cjkCompositionSuspendsThenRestoresInlineAndPaste() {
        val h = harness {
            enabledLanguages = listOf(
                org.iosclone.keyboard.layout.LanguageLayout.QWERTY,
                org.iosclone.keyboard.layout.LanguageLayout.KOREAN,
                org.iosclone.keyboard.layout.LanguageLayout.JAPANESE,
                org.iosclone.keyboard.layout.LanguageLayout.CHINESE_PINYIN
            )
        }
        val bar = h.service.inlineBarForTest()!!
        h.service.onLanguageSelected(org.iosclone.keyboard.layout.LanguageLayout.KOREAN); h.settle()
        putClip(h, "cjk copy")
        val fake = submitFakeInlineChip(h)
        h.idle(100); h.settle()
        assertTrue(h.strip.inlineMode)
        // Korean composition start suspends inline and hides paste.
        h.service.onText("ㅎ", -1f, -1f); h.idle(120); h.settle()
        assertTrue("Korean composition active", h.service.isComposing())
        assertTrue("Korean composition suspends bar", bar.isSuspendedForTest())
        assertNull("displayed chip detached while composing", fake.parent)
        assertFalse("paste hidden during composition", h.pasteChip.hasOfferForTest())
        // Space ends Korean composition and restores the latest committed generation.
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(120); h.settle()
        assertFalse("bar restored after Korean composition", bar.isSuspendedForTest())
        assertNotNull("inline chip reattached after composition", fake.parent)
        assertTrue("inline lane restored", h.strip.inlineMode)
        assertTrue("paste restored", h.pasteChip.hasOfferForTest())

        // Japanese composition start via kana candidate, then backspace to empty restores.
        h.service.onLanguageSelected(org.iosclone.keyboard.layout.LanguageLayout.JAPANESE); h.settle()
        h.idle(100); h.settle()
        h.service.onText("k", -1f, -1f); h.idle(120); h.settle()
        assertTrue("Japanese composition suspends bar", bar.isSuspendedForTest())
        assertFalse("paste hidden during Japanese composition", h.pasteChip.hasOfferForTest())
        h.service.onDelete(); h.idle(150); h.settle()
        assertFalse("bar restored after JP backspace ends composition", bar.isSuspendedForTest())
        assertTrue("inline lane restored", h.strip.inlineMode)
        // Candidate selection via space also ends composition and restores.
        h.service.onText("k", -1f, -1f); h.service.onText("a", -1f, -1f); h.idle(100); h.settle()
        assertTrue(bar.isSuspendedForTest())
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(150); h.settle()
        assertFalse("bar restored after candidate selection", bar.isSuspendedForTest())

        // Chinese composition start/end via backspace restores as well.
        h.service.onLanguageSelected(org.iosclone.keyboard.layout.LanguageLayout.CHINESE_PINYIN); h.settle()
        h.idle(100); h.settle()
        h.service.onText("n", -1f, -1f); h.idle(120); h.settle()
        assertTrue(bar.isSuspendedForTest())
        h.service.onDelete(); h.idle(150); h.settle()
        assertFalse(bar.isSuspendedForTest())
        assertTrue(h.strip.inlineMode)
    }

    @Test fun languageOverlayToolsPopupAndLoupesHideAndRestoreStripContent() {
        val h = harness()
        putClip(h, "blocker copy")
        val fake = submitFakeInlineChip(h)
        val bar = h.service.inlineBarForTest()!!
        h.idle(100); h.settle()
        assertTrue(h.strip.inlineMode)
        // Language download overlay loading and failure both block.
        val overlay = h.service.languageOverlayForTest()!!
        overlay.showDownloading("Spanish", 2)
        h.service.inlineSyncForTest(); h.idle(80)
        assertTrue("loading overlay suspends inline", bar.isSuspendedForTest())
        assertFalse("loading overlay hides paste", h.pasteChip.hasOfferForTest())
        overlay.showFailed("Spanish", "English")
        h.service.inlineSyncForTest(); h.idle(80)
        assertTrue("failure overlay suspends inline", bar.isSuspendedForTest())
        assertFalse("failure overlay hides paste", h.pasteChip.hasOfferForTest())
        overlay.hide(); h.service.inlineSyncForTest(); h.idle(120); h.settle()
        assertFalse("overlay clear restores bar", bar.isSuspendedForTest())
        assertTrue("overlay clear restores inline", h.strip.inlineMode)
        assertTrue("overlay clear restores paste", h.pasteChip.hasOfferForTest())
        // Tools popup blocks and dismiss restores.
        h.service.showToolsBar(null); h.idle(100)
        h.service.inlineSyncForTest(); h.idle(80)
        if (org.iosclone.keyboard.view.ToolsBar.anyShowing()) {
            assertTrue("tools popup suspends inline", bar.isSuspendedForTest())
            assertFalse("tools popup hides paste", h.pasteChip.hasOfferForTest())
            org.iosclone.keyboard.view.ToolsBar.dismissAll(); h.idle(120); h.settle()
            assertFalse("tools dismiss restores bar", bar.isSuspendedForTest())
            assertTrue(h.strip.inlineMode)
        }
        // In-strip loupe fallback blocks; clearing restores.
        h.strip.showLoupe("before", "after"); h.service.inlineSyncForTest(); h.idle(80)
        assertTrue("in-strip loupe suspends inline", bar.isSuspendedForTest())
        assertFalse("in-strip loupe hides paste", h.pasteChip.hasOfferForTest())
        h.strip.showLoupe(null); h.service.inlineSyncForTest(); h.idle(120); h.settle()
        assertFalse("loupe clear restores bar", bar.isSuspendedForTest())
        // Floating cursor loupe (trackpad) blocks; hiding restores.
        h.service.keyPopupOverlayForTest()?.showCursorLoupe(100f, 60f, 40f, "a", "b")
        h.service.inlineSyncForTest(); h.idle(80)
        assertTrue("floating loupe suspends inline", bar.isSuspendedForTest())
        assertFalse("floating loupe hides paste", h.pasteChip.hasOfferForTest())
        h.service.keyPopupOverlayForTest()?.hideCursorLoupe()
        h.service.inlineSyncForTest(); h.idle(120); h.settle()
        assertFalse("floating loupe clear restores", bar.isSuspendedForTest())
        assertTrue(h.strip.inlineMode)
        assertNotNull(fake.parent)
    }
}
