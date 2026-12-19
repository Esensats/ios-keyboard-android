package org.iosclone.keyboard.ui

import android.view.MotionEvent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.service.FloatHandleView
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.ui.IOSSettingsScreen
import org.iosclone.keyboard.settings.ui.IOSSettingsTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Settings screen used the way a person does: scroll to a row, tap it, pick from the
 * sheet. Each tap must change the setting the keyboard reads. (Own Android 15 sandbox,
 * like DialogFitTest, so other Compose tests can't leave state behind.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class SettingsTapTest {
    @get:Rule val compose = createComposeRule()
    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()
    private lateinit var prefs: KeyboardPreferences

    private fun open() {
        ctx.getSharedPreferences("ios_keyboard_prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        prefs = KeyboardPreferences(ctx)
        org.iosclone.keyboard.i18n.I18n.load(ctx, "en")
        compose.setContent { IOSSettingsTheme { IOSSettingsScreen(prefs) } }
        compose.waitForIdle()
    }

    private fun tap(text: String, substring: Boolean = false) {
        compose.inTabs(text, substring = substring).scrollAndTap()
        compose.waitForIdle()
    }

    @After fun english() { org.iosclone.keyboard.i18n.I18n.load(ctx, "en") }

    @Test fun everyNewToggleFlipsItsSetting() {
        open()
        val toggles: List<Pair<String, () -> Boolean>> = listOf(
            "Comma Key (,) Near Spacebar" to { prefs.showCommaKey },
            "Period Key (.) Near Spacebar" to { prefs.showPeriodKey },
            "Floating Keyboard" to { prefs.floatingKeyboard },
            "Show Swipe Trail" to { prefs.showGlideTrail },
            "Multilingual Typing" to { prefs.multilingualTyping },
            "Swipe Left on ⌫ to Delete Words" to { prefs.swipeToDeleteWords },
            "Keys Below the Keyboard" to { prefs.keysBelowKeyboard },
        )
        for ((title, read) in toggles) {
            val before = read()
            tap(title)
            assertEquals("$title flips", !before, read())
            tap(title)
            assertEquals("$title flips back", before, read())
        }
    }

    @Test fun appLanguageChangesTheAppAndTheKeyboard() {
        open()
        tap("System Language")   // the App Language row (its header has the same name)
        tap("Français")
        assertEquals("fr", prefs.appLanguage)
        assertEquals("fr", org.iosclone.keyboard.i18n.I18n.current)
        assertEquals(LanguageLayout.AZERTY, prefs.activeLanguage)
        // The screen is French now.
        assertTrue(compose.onAllNodesWithText("Langue de l'app", substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.inTabs("Clavier flottant").performScrollTo()
    }

    @Test fun pickingAnAiServiceFillsItIn() {
        open()
        tap("AI Service")
        tap("Groq")
        assertEquals("custom", prefs.aiProvider)
        assertEquals("groq", prefs.aiPreset)
        assertEquals("https://api.groq.com/openai/v1", prefs.customAiBaseUrl)
        assertTrue(prefs.customAiModel.isNotBlank())
        compose.inTabs("Server Address").performScrollTo()
        compose.inTabs("API Key").performScrollTo()
        // Back to Gemini.
        tap("AI Service")
        tap("Google Gemini")
        assertEquals("gemini", prefs.aiProvider)
    }

    @Test fun soundVibrationAndAnimationPickers() {
        open()
        tap("Sound")
        tap("Typewriter")
        assertEquals("typewriter", prefs.soundPack)
        tap("Vibration Pattern")
        tap("Double Tap")
        assertEquals("double", prefs.hapticPattern)
        tap("Typing Animation")
        tap("Bounce")
        assertEquals("bounce", prefs.keyPressAnimation)
        tap("Typing Animation")
        tap("Classic Android")
        assertEquals("classic", prefs.keyPressAnimation)
        tap("Blue Accents")
        assertTrue(prefs.blueAccents)
        tap("Original Key Size")
        assertTrue(prefs.originalKeySize)
    }

    @Test fun resetKeyboardDictionaryWipesLearnedWords() {
        val db = org.iosclone.keyboard.dictionary.UserDictionaryDb.getInstance(ctx)
        repeat(4) { db.insertOrIncrementWord("zorblax", "QWERTY") }
        assertTrue(db.learnedWordCount() > 0)
        open()
        tap("Reset Keyboard Dictionary")
        compose.onNodeWithText("Reset Dictionary").performClick()
        compose.waitForIdle()
        assertEquals(0, db.learnedWordCount())
    }
}

/** The keyboard used with real touches: finger down, move, up on the actual views. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class KeyboardTouchTest {
    private fun <T> find(v: android.view.View, cls: Class<T>): T? {
        if (cls.isInstance(v)) return cls.cast(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), cls)?.let { return it }
        return null
    }

    @Test fun commaKeyTogglesLiveAndTypes() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertTrue(h.keyboard.layout!!.rows.flatten().none { it.label == "," })
        h.prefs.showCommaKey = true; h.idle(300); h.settle()
        val comma = h.keyboard.layout!!.rows.last().first { it.label == "," }
        h.forceCase = true
        h.tapType("hi")
        h.tapKey(comma)
        assertTrue(h.text, h.text.endsWith(","))
        // Left of the space bar, on the letters page only.
        val bottom = h.keyboard.layout!!.rows.last()
        assertTrue(bottom.indexOfFirst { it.label == "," } < bottom.indexOfFirst { it.keyType == KeyType.SPACE })
        h.service.onModeChange(KeyboardMode.NUMERIC); h.settle()
        assertTrue(h.keyboard.layout!!.rows.last().none { it.label == "," })
        h.prefs.showCommaKey = false; h.idle(300)
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertTrue(h.keyboard.layout!!.rows.flatten().none { it.label == "," })
    }

    @Test fun floatingKeyboardDragsByTouchAndTypes() {
        val h = TypingHarness { floatingKeyboard = true; floatingBottomDp = 60; floatingX = 0.5f }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val root = (h.root as android.widget.FrameLayout).getChildAt(0)
        val sw = h.root.resources.displayMetrics.widthPixels
        assertEquals("92% wide by default", (sw * 0.92f).toInt(), root.layoutParams.width)
        val handle = find(h.root, FloatHandleView::class.java)!!
        assertTrue("handle is a real grab area", handle.layoutParams.height >= (24 * h.root.resources.displayMetrics.density).toInt())
        val lp0 = root.layoutParams as android.widget.FrameLayout.LayoutParams
        val left0 = lp0.leftMargin; val bottom0 = lp0.bottomMargin
        // A finger on the handle, dragged up-left in small steps, then lifted.
        var t = 0L
        fun ev(a: Int, x: Float, y: Float) { handle.dispatchTouchEvent(MotionEvent.obtain(0, t, a, x, y, 0)); t += 16 }
        ev(MotionEvent.ACTION_DOWN, 300f, 20f)
        for (i in 1..20) ev(MotionEvent.ACTION_MOVE, 300f - i * 2f, 20f - i * 15f)
        ev(MotionEvent.ACTION_UP, 260f, -280f)
        h.idle(100)
        val lp = root.layoutParams as android.widget.FrameLayout.LayoutParams
        if (sw - root.layoutParams.width > 40) assertEquals("moved left", left0 - 40, lp.leftMargin)
        assertEquals("moved up", bottom0 + 300, lp.bottomMargin)
        assertTrue("position saved", h.prefs.floatingBottomDp > 60)
        // Typing still works by tapping the moved keys.
        h.settle()
        h.forceCase = true
        h.tapType("hello")
        assertEquals("hello", h.text.lowercase())
    }

    @Test fun soundPackIsLoadedByTheKeyboard() {
        val h = TypingHarness { soundEnabled = true; soundPack = "typewriter" }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val fb = h.keyboard.audioHapticFeedback!!
        assertTrue(fb.packSoundIdForTest(org.iosclone.keyboard.audio.SoundType.STANDARD) != 0)
        // Switching live loads the new pack.
        h.prefs.soundPack = "bubble"; h.idle(300)
        assertTrue(fb.packSoundIdForTest(org.iosclone.keyboard.audio.SoundType.RETURN_SPACE) != 0)
        h.forceCase = true
        h.tapType("ok")   // and typing with it doesn't crash
        assertEquals("ok", h.text.lowercase())
    }

    @Test fun eachVibrationPatternVibratesDifferently() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        @Suppress("DEPRECATION")
        val vib = ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE) as android.os.Vibrator
        val shadow = org.robolectric.Shadows.shadowOf(vib)
        val seen = HashMap<String, String>()
        for (pattern in listOf("ios", "crisp", "soft", "strong", "double")) {
            val h = TypingHarness { hapticsEnabled = true; hapticsIntensity = 70; hapticPattern = pattern }
            h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
            h.tapKey(h.keyLabeled("a"))
            assertTrue("$pattern vibrated", shadow.isVibrating || shadow.milliseconds > 0 || shadow.pattern != null || shadow.effectId != 0)
            seen[pattern] = "${shadow.effectId}/${shadow.milliseconds}/${shadow.pattern?.joinToString(",")}"
        }
        // All differ, except that Soft can equal the iOS tick on motors without amplitude control.
        assertTrue("patterns feel different: $seen", seen.values.toSet().size >= 4)
    }

    /** 1.6.0: Custom pattern = the pulse length the user set, longer for ⌫ / space / return. */
    @Test fun customVibrationPattern_usesPulseLength() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        @Suppress("DEPRECATION")
        val vib = ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE) as android.os.Vibrator
        val shadow = org.robolectric.Shadows.shadowOf(vib)
        for (ms in listOf(8, 30)) {
            val h = TypingHarness { hapticsEnabled = true; hapticsIntensity = 70; hapticPattern = "custom"; hapticCustomMs = ms }
            h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
            h.tapKey(h.keyLabeled("a"))
            assertEquals("letter pulse", ms.toLong(), shadow.milliseconds)
            h.tapKey(h.keyOf(org.iosclone.keyboard.layout.KeyType.SPACE))
            assertEquals("space pulse", (ms * 1.3f).toInt().toLong(), shadow.milliseconds)
        }
        // Default stays iOS.
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("ios_keyboard_prefs", 0).edit().clear().commit()
        assertEquals("ios", org.iosclone.keyboard.settings.KeyboardPreferences(ctx).hapticPattern)
        assertEquals("ios", org.iosclone.keyboard.settings.KeyboardPreferences(ctx).soundPack)
    }

    @Test fun bounceAndGlowAnimations() {
        val h = TypingHarness { keyPressAnimation = "bounce" }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val k = h.keyLabeled("g")
        var t = 0L
        fun ev(a: Int) { h.keyboard.dispatchTouchEvent(MotionEvent.obtain(0, t, a, k.bounds.centerX(), k.bounds.centerY(), 0)); t += 16 }
        ev(MotionEvent.ACTION_DOWN); h.idle(16)
        val bmp = android.graphics.Bitmap.createBitmap(h.keyboard.width, h.keyboard.height, android.graphics.Bitmap.Config.ARGB_8888)
        h.keyboard.draw(android.graphics.Canvas(bmp))
        assertEquals("pressed key dips", org.iosclone.keyboard.view.IOSKeyboardView.BOUNCE_DOWN, h.keyboard.keyScaleForTest(k), 0.001f)
        ev(MotionEvent.ACTION_UP)
        h.keyboard.draw(android.graphics.Canvas(bmp))
        h.idle(500); h.keyboard.draw(android.graphics.Canvas(bmp))
        assertEquals("springs back", 1f, h.keyboard.keyScaleForTest(k), 0.001f)
        assertEquals("g", h.text.lowercase())
        // Glow draws fine while typing.
        h.prefs.keyPressAnimation = "glow"; h.idle(300)
        h.forceCase = true
        h.tapType("lo")
        h.keyboard.draw(android.graphics.Canvas(bmp))
        assertEquals("glo", h.text.lowercase())
    }

    @Test fun blueAccentsSwitchLive() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val graphite = h.keyboard.currentTheme.returnKeyBlue
        assertTrue(graphite != 0xFF007AFF.toInt())
        h.prefs.blueAccents = true; h.idle(300); h.settle()
        assertEquals(0xFF007AFF.toInt(), h.keyboard.currentTheme.returnKeyBlue)
        assertEquals(0xFFFFFFFF.toInt(), h.keyboard.currentTheme.returnKeyText)
        h.forceCase = true
        h.tapType("blue")
        assertEquals("blue", h.text.lowercase())
        h.prefs.blueAccents = false; h.idle(300); h.settle()
        assertEquals(graphite, h.keyboard.currentTheme.returnKeyBlue)
    }

    private fun touch(h: TypingHarness, a: Int, x: Float, y: Float, t: Long) =
        h.keyboard.dispatchTouchEvent(MotionEvent.obtain(0, t, a, x, y, 0)).also { h.idle(0) }

    @Test fun quickTapThatRollsTypesTheKeyItLandedOn() {
        val h = TypingHarness { autocorrectEnabled = false }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val g = h.keyLabeled("g")
        val x0 = g.bounds.centerX(); val y0 = g.bounds.centerY(); val roll = g.bounds.width() * 0.75f
        // Fast tap: lands on g, the thumb rolls onto h, lifts 60 ms later → g.
        touch(h, MotionEvent.ACTION_DOWN, x0, y0, 0)
        h.idle(30); touch(h, MotionEvent.ACTION_MOVE, x0 + roll, y0, 30)
        h.idle(30); touch(h, MotionEvent.ACTION_UP, x0 + roll, y0, 60)
        h.idle(50)
        assertEquals("g", h.text)
        // A slow, deliberate slide onto h still types h (iOS).
        touch(h, MotionEvent.ACTION_DOWN, x0, y0, 1000)
        h.idle(150); touch(h, MotionEvent.ACTION_MOVE, x0 + roll, y0, 1150)
        h.idle(250); touch(h, MotionEvent.ACTION_UP, x0 + roll, y0, 1400)
        h.idle(50)
        assertEquals("gh", h.text)
    }

    @Test fun spaceBarWinsTheEdgeOfThePeriodKey() {
        val h = TypingHarness { showPeriodKey = true; doubleSpacePeriodEnabled = false; autocorrectEnabled = false }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val row = h.keyboard.layout!!.rows.last()
        val dot = row.first { it.label == "." }
        h.forceCase = true
        h.tapType("a")
        // Inner edge of "." (next to space) → space.
        val inner = if (row[row.indexOf(dot) - 1].keyType == KeyType.SPACE) dot.bounds.left + dot.bounds.width() * 0.2f else dot.bounds.right - dot.bounds.width() * 0.2f
        touch(h, MotionEvent.ACTION_DOWN, inner, dot.bounds.centerY(), 0); touch(h, MotionEvent.ACTION_UP, inner, dot.bounds.centerY(), 40); h.idle(50)
        assertEquals("a ", h.text)
        // Outer side → period.
        val outer = if (row[row.indexOf(dot) - 1].keyType == KeyType.SPACE) dot.bounds.right - dot.bounds.width() * 0.2f else dot.bounds.left + dot.bounds.width() * 0.2f
        touch(h, MotionEvent.ACTION_DOWN, outer, dot.bounds.centerY(), 500); touch(h, MotionEvent.ACTION_UP, outer, dot.bounds.centerY(), 540); h.idle(50)
        assertTrue(h.text, h.text.endsWith("."))
    }

    @Test fun backspacingIntoAWordShowsItsSuggestions() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.forceCase = true
        h.tapType("i like apples ")
        val del = h.keyOf(KeyType.DELETE)
        repeat(3) { h.tapKey(del, 0f) }
        assertTrue(h.text, h.text.endsWith("appl"))
        assertTrue("bar knows we're editing 'appl': ${h.suggestions}", h.suggestions.any { it.lowercase().startsWith("apple") })
    }

    @Test fun typosAreNotLearnedSoEasily() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val e = org.iosclone.keyboard.dictionary.DictionaryEngine.shared(ctx)
        e.setLanguage(LanguageLayout.QWERTY)
        val t = System.currentTimeMillis() + 30_000
        while (!e.isReady && System.currentTimeMillis() < t) Thread.sleep(30)
        assertEquals(7, e.timesNeededToLearnForTest("becuase"))
        assertEquals(3, e.timesNeededToLearnForTest("zorblax"))
        repeat(4) { e.onWordCommitted("becuase") }
        assertTrue("4 times isn't enough for a typo", !e.isKnownWord("becuase"))
        repeat(3) { e.onWordCommitted("becuase") }
        assertTrue("7 times: the user means it", e.isKnownWord("becuase"))
    }

    @Test fun globeStaysInTheCornerWithEmojiInTheRow() {
        val h = TypingHarness { keysBelowKeyboard = true; emojiKeyInRow = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertEquals(KeyType.GLOBE, h.keyboard.layout!!.barLeftKey)
        assertTrue(h.keyboard.layout!!.rows.last().any { it.keyType == KeyType.EMOJI })
    }

    @Test fun originalKeySizeToggle() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val newW = h.keyLabeled("q").bounds.width(); val newH = h.keyboard.height
        h.prefs.originalKeySize = true; h.idle(300); h.settle()
        val oldW = h.keyLabeled("q").bounds.width(); val oldH = h.keyboard.height
        assertTrue("original keys are narrower ($oldW < $newW)", oldW < newW)
        assertTrue("and the keyboard taller ($oldH > $newH)", oldH > newH)
        h.forceCase = true
        h.tapType("ok")
        assertEquals("ok", h.text.lowercase())
    }

    private fun copy(h: TypingHarness, text: String) {
        val cm = org.robolectric.RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("t", text))
        // Robolectric's clipboard shadow stamps clips with uptime instead of wall time.
        setClipTimestamp(cm.primaryClipDescription!!, System.currentTimeMillis())
        val field = org.iosclone.keyboard.service.IOSInputMethodService::class.java.getDeclaredField("clipboardHelper").apply { isAccessible = true }
        (field.get(h.service) as org.iosclone.keyboard.clipboard.ClipboardManagerHelper).onClipboardChangedForTest()
    }

    private fun setClipTimestamp(description: android.content.ClipDescription, timestamp: Long) {
        try {
            android.content.ClipDescription::class.java.getMethod("setTimestamp", java.lang.Long.TYPE)
                .invoke(description, timestamp)
        } catch (_: Exception) {
            val f = android.content.ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
            f.setLong(description, timestamp)
        }
    }

    private fun tapBarCentre(h: TypingHarness) {
        val chip = h.pasteChip
        val x = chip.width / 2f; val y = chip.height / 2f
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(50)
    }

    @Test fun hugeCopiesArePastedWhole() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.field.filters = arrayOf()   // the test field's own 5000-character cap (apps set their own)
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val big = (1..6000).joinToString("") { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"[(it * 7) % 64].toString() }
        copy(h, big); h.idle(200); h.settle()
        val preview = h.service.quickPasteForTest()
        assertTrue("offered in the bar", preview != null && preview.length <= 160)
        // Drawing the pill with it is quick.
        val bmp = android.graphics.Bitmap.createBitmap(h.pasteChip.width.coerceAtLeast(1), h.pasteChip.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        val t0 = System.nanoTime(); repeat(10) { h.pasteChip.draw(android.graphics.Canvas(bmp)) }
        val ms = (System.nanoTime() - t0) / 1e6 / 10
        assertTrue("bar draws in ${"%.1f".format(ms)} ms", ms < 40)
        tapBarCentre(h)
        assertEquals("all characters pasted", big.length, h.text.length)
        assertEquals(big, h.text)
        // In the clipboard history too.
        val clips = org.iosclone.keyboard.clipboard.ClipboardDatabase(org.robolectric.RuntimeEnvironment.getApplication()).getAllClips()
        assertTrue(clips.any { it.text == big })
    }

    /**
     * Holding a clip opens Pin / Copy / Delete. That menu must never take focus from the app's
     * text field: on a phone, that made Android hide the keyboard, bring it back, hide it… in a loop.
     */
    @Test fun clipMenuNeverTakesFocusFromTheApp() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        copy(h, "Testing the clipboard crashed bugs!!!!"); h.idle(200); h.settle()
        // Clipboard icon at the end of the bar opens the drawer.
        val st = h.strip; val x = st.width - 20f; val y = st.height / 2f
        fun openDrawer() {
            st.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
            st.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0)); h.idle(100)
        }
        fun find(v: android.view.View): org.iosclone.keyboard.view.ClipboardDrawerView? =
            v as? org.iosclone.keyboard.view.ClipboardDrawerView ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        fun rows(v: android.view.View, out: MutableList<android.view.View> = ArrayList()): List<android.view.View> {
            if (v.hasOnClickListeners() && v.isLongClickable) out += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) rows(v.getChildAt(i), out)
            return out
        }
        openDrawer()
        val drawer = find(h.root)!!
        assertEquals(android.view.View.VISIBLE, drawer.visibility)
        rows(drawer)[0].performLongClick(); h.idle(200)
        val menu = org.iosclone.keyboard.view.IOSContextMenu.lastForTest()!!
        val popup = menu.popupForTest()!!
        assertTrue("menu shown", popup.isShowing)
        assertFalse("menu must not take focus from the app", popup.isFocusable)
        // Keyboard hides while the menu is up: the menu goes too, nothing left floating.
        h.service.onFinishInputView(true); h.service.onWindowHidden(); h.idle(100)
        assertFalse(org.iosclone.keyboard.view.IOSContextMenu.anyOpenForTest())
        // And it all still works when it comes back.
        h.service.onWindowShown(); h.service.onStartInputView(h.info, true); h.idle(200); h.settle()
        openDrawer()
        rows(drawer)[0].performClick(); h.idle(100)
        assertEquals("Testing the clipboard crashed bugs!!!!", h.text)
        // Pin from the menu works too.
        openDrawer()
        rows(drawer)[0].performLongClick(); h.idle(200)
        val pinView = org.iosclone.keyboard.view.IOSContextMenu.lastForTest()!!.popupForTest()!!.contentView
        fun clickText(v: android.view.View, t: String): Boolean {
            if (v is android.widget.TextView && v.text.toString() == t) { (v.parent as? android.view.View)?.takeIf { it.hasOnClickListeners() }?.performClick() ?: v.performClick(); return true }
            return v is android.view.ViewGroup && (0 until v.childCount).any { clickText(v.getChildAt(it), t) }
        }
        assertTrue(clickText(pinView, "Pin")); h.idle(100)
        assertTrue(org.iosclone.keyboard.clipboard.ClipboardDatabase(org.robolectric.RuntimeEnvironment.getApplication()).getAllClips().any { it.isPinned })
    }

    @Test fun aPastedClipIsNotOfferedAgain() {
        val h = TypingHarness { clipboardAutoSuggest = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        copy(h, "see you at 8"); h.idle(200); h.settle()
        assertEquals("see you at 8", h.service.quickPasteForTest())
        tapBarCentre(h)
        assertEquals("see you at 8", h.text)
        // Switching to numbers and back: no second offer.
        h.service.onModeChange(KeyboardMode.NUMERIC); h.settle()
        assertEquals(null, h.service.quickPasteForTest())
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertEquals(null, h.service.quickPasteForTest())
        // The app's own Paste menu also counts as pasting it.
        copy(h, "call me later"); h.idle(200); h.settle()
        assertEquals("call me later", h.service.quickPasteForTest())
        h.ic.commitText(" call me later", 1); h.idle(50)
        val end = h.field.text.length
        h.service.onUpdateSelection(end - 1, end - 1, end, end, -1, -1); h.idle(50)
        assertEquals(null, h.service.quickPasteForTest())
    }

    /** Classic Android: the touched key highlights (like Gboard), with no letter preview bubble. */
    @Test fun classicAndroidHighlightsTheKeyWithoutAPreview() {
        val h = TypingHarness { keyPressAnimation = "classic"; keyPopupsEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val k = h.keyLabeled("m")
        val w = h.root.width; val hh = h.root.height
        fun shot() = android.graphics.Bitmap.createBitmap(w, hh, android.graphics.Bitmap.Config.ARGB_8888).also { h.root.draw(android.graphics.Canvas(it)) }
        fun keys() = android.graphics.Bitmap.createBitmap(h.keyboard.width, h.keyboard.height, android.graphics.Bitmap.Config.ARGB_8888).also { h.keyboard.draw(android.graphics.Canvas(it)) }
        val idleKeys = keys()
        val idle = shot()
        h.keyboard.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, k.bounds.centerX(), k.bounds.centerY(), 0)); h.idle(120)
        val down = shot()
        // Where the key is on screen (the keyboard view sits inside the root).
        val kl = IntArray(2); h.keyboard.getLocationInWindow(kl); val rl = IntArray(2); h.root.getLocationInWindow(rl)
        val ox = kl[0] - rl[0]; val oy = kl[1] - rl[1]
        val kx0 = ox + k.bounds.left.toInt(); val kx1 = ox + k.bounds.right.toInt()
        val ky0 = oy + k.bounds.top.toInt(); val ky1 = oy + k.bounds.bottom.toInt()
        var inside = 0; var outside = 0
        for (y in 0 until hh step 2) for (x in 0 until w step 2) if (idle.getPixel(x, y) != down.getPixel(x, y)) {
            if (x in kx0..kx1 && y in ky0..ky1) inside++ else outside++
        }
        assertTrue("the touched key highlights ($inside px changed)", inside > 20)
        assertEquals("nothing else changes: no preview bubble, no bounce", 0, outside)
        h.keyboard.dispatchTouchEvent(MotionEvent.obtain(0, 60, MotionEvent.ACTION_UP, k.bounds.centerX(), k.bounds.centerY(), 0)); h.idle(300)
        assertEquals("m", h.text.lowercase())
        // (The bar above now shows words for "m", so only the keys are compared.)
        assertTrue("keys back to normal after letting go", idleKeys.sameAs(keys()))
    }

    @Test fun letterPreviewEasesInAndSettles() {
        val p = org.iosclone.keyboard.view.KeyMagnifierPopup()
        val key = org.iosclone.keyboard.layout.KeyDefinition(code = 'a'.code, label = "a")
        key.bounds.set(100f, 300f, 200f, 420f)
        p.onKeyDown(key)
        assertTrue("easing in right after the press", p.isAnimating())
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(org.iosclone.keyboard.view.KeyMagnifierPopup.APPEAR_MS + 5))
        assertTrue("then still (no endless redraws)", !p.isAnimating())
        val bmp = android.graphics.Bitmap.createBitmap(400, 500, android.graphics.Bitmap.Config.ARGB_8888)
        p.draw(android.graphics.Canvas(bmp), key, org.iosclone.keyboard.theme.ThemeColors.Dark, 3f, 400f)
    }

    @Test fun itLearnsTheFixesYouMake() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.forceCase = true
        val e = org.iosclone.keyboard.dictionary.DictionaryEngine.shared(org.robolectric.RuntimeEnvironment.getApplication())
        h.tapType("i said nosjjssjtsj ")
        assertTrue("too garbled to fix on its own: ${h.text}", h.text.endsWith("nosjjssjtsj "))
        // The user fixes it by hand: backspace it all away, type the word they meant.
        val del = h.keyOf(KeyType.DELETE)
        repeat("nosjjssjtsj ".length) { h.tapKey(del, 0f) }
        h.tapType("nothing ")
        assertTrue(h.text, h.text.endsWith("said nothing "))
        assertEquals("nothing", e.learnedFixFor("nosjjssjtsj"))
        // Next time the same slip is fixed by itself.
        h.tapType("nosjjssjtsj ")
        assertTrue(h.text, h.text.endsWith("nothing nothing "))
        // Undoing that correction (delete right after) means "I meant it": the fix is dropped.
        h.tapKey(del, 0f)
        assertTrue(h.text, h.text.endsWith("nosjjssjtsj"))
        assertEquals(null, e.learnedFixFor("nosjjssjtsj"))
    }

    @Test fun vowelSlipsAreFixedWithRealTaps() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.forceCase = true
        h.tapType("what hoopens ")
        assertTrue(h.text, h.text.lowercase().endsWith("what happens "))
    }

    @Test fun germanUmlautsTypeWithRealTaps() {
        val h = TypingHarness { enabledLanguages = listOf(LanguageLayout.QWERTZ); activeLanguage = LanguageLayout.QWERTZ; autocorrectEnabled = false }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.forceCase = true
        h.tapType("schön übel ärger")
        assertEquals("schön übel ärger", h.text.lowercase())
    }

    @Test fun spaceBelowTheKeysSliderLive() {
        org.iosclone.keyboard.service.IOSInputMethodService.gestureNavigationForTest = true
        try {
            val h = TypingHarness()
            h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
            val before = h.keyboard.height
            h.prefs.spaceBelowPercent = 0; h.idle(300); h.settle()
            assertTrue("shrinks live: $before → ${h.keyboard.height}", h.keyboard.height < before)
            h.forceCase = true
            h.tapType("ok")
            assertEquals("ok", h.text.lowercase())
        } finally { org.iosclone.keyboard.service.IOSInputMethodService.gestureNavigationForTest = null }
    }
}

/** A foldable / tablet: Auto narrows, and the Width slider at 100% is really full width. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w840dp-h900dp-xxhdpi")
class WideScreenTouchTest {
    @Test fun fullWidthWhenChosen() {
        val h = TypingHarness()
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val autoW = h.keyboard.layout!!.keyArea.width()
        val w = h.keyboard.width.toFloat()
        assertTrue("auto narrows ($autoW of $w)", autoW < w * 0.9f)
        // Drag Width to the end (100%): really full width, live.
        h.prefs.keyboardWidthPercent = 100; h.idle(300); h.settle()
        val fullW = h.keyboard.layout!!.keyArea.width()
        assertTrue("full width ($fullW of ${h.keyboard.width})", fullW > h.keyboard.width * 0.97f)
        h.forceCase = true
        h.tapType("wide")
        assertEquals("wide", h.text.lowercase())
        // Automatic Width brings Auto back.
        h.prefs.resetKeyboardWidth(); h.idle(300); h.settle()
        assertTrue(h.keyboard.layout!!.keyArea.width() < h.keyboard.width * 0.9f)
    }
}
