package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.view.View
import android.view.inputmethod.EditorInfo
import org.iosclone.keyboard.clipboard.ClipState
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.dictionary.DictionaryEngine
import org.iosclone.keyboard.dictionary.UserDictionaryDb
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.service.IOSInputMethodService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Field privacy in onStartInput, post-paste protection, learning/undo/Translate gates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class FieldPrivacyRuntimeTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var rec: RecordingInputConnection? = null

    private fun harness(inputType: Int = EditorInfo.TYPE_CLASS_TEXT, configure: org.iosclone.keyboard.settings.KeyboardPreferences.() -> Unit = {}): TypingHarness {
        val h = TypingHarness(
            inputType = inputType,
            configure = {
                clipboardAutoSuggest = true
                clipboardHistoryEnabled = true
                configure()
            },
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
        try {
            ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(d, ts)
        } catch (_: Exception) {
            val f = ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
            f.setLong(d, ts)
        }
    }

    private fun putClip(h: TypingHarness, text: String, sensitive: Boolean = false, ts: Long = System.currentTimeMillis() - 1000) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("test", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(clip)
        setTimestamp(cm.primaryClipDescription!!, ts)
        helper(h).resetCountersForTest()
        helper(h).onClipboardChangedForTest()
        h.idle(120); h.settle()
    }

    private fun tapChip(h: TypingHarness) {
        val chip = h.pasteChip
        val x = chip.width / 2f; val y = chip.height / 2f
        chip.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, x, y, 0))
        chip.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 40, android.view.MotionEvent.ACTION_UP, x, y, 0))
        h.idle(80)
    }

    private fun startField(h: TypingHarness, info: EditorInfo, restarting: Boolean = false) {
        h.service.onStartInput(info, restarting)
        h.service.onStartInputView(info, restarting)
        h.settle()
    }

    private fun normalInfo() = EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_NONE }
    private fun passwordInfo() = EditorInfo().apply {
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_NONE
    }
    private fun numericPasswordInfo() = EditorInfo().apply {
        inputType = EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_NONE
    }

    @Test fun numericAndTextPasswordFlagsApplyInOnStartInputBeforeClipboardWork() {
        val h = harness()
        for (info in listOf(passwordInfo(), numericPasswordInfo(),
            EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING })) {
            startField(h, info, restarting = false)
            assertTrue("helper masked for ${info.inputType}", helper(h).isMasked())
            val text = "clip in protected ${info.inputType}"
            putClip(h, text)
            assertEquals("payload never read", 0, helper(h).payloadReads)
            assertTrue(helper(h).snapshot() is ClipState.Offer && (helper(h).snapshot() as ClipState.Offer).kind == org.iosclone.keyboard.clipboard.ClipKind.REDACTED)
            assertNull(h.service.quickPasteForTest())
            assertTrue(org.iosclone.keyboard.clipboard.ClipboardDatabase(app).getAllClips().none { it.text == text })
        }
        // Incognito preference dynamically protects the current field and restores when off.
        val h2 = harness { incognitoMode = true }
        startField(h2, normalInfo(), restarting = false)
        assertTrue(helper(h2).isMasked())
        val secret = "incognito copy"
        putClip(h2, secret)
        assertEquals(0, helper(h2).payloadReads)
        assertTrue(org.iosclone.keyboard.clipboard.ClipboardDatabase(app).getAllClips().none { it.text == secret })
        h2.prefs.incognitoMode = false
        h2.idle(200)
        h2.service.onStartInputView(h2.info, true); h2.settle()
        assertFalse(helper(h2).isMasked())
        assertFalse(DictionaryEngine.shared(h2.service).incognito)
    }

    @Test fun enteringProtectedFieldClearsRuntimeAndBlocksAutocorrectLearningHistory() {
        val h = harness { swipeUndoRedo = true }
        h.reportSelectionChanges()
        h.service.onText("h", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onText("l", -1f, -1f); h.service.onText("o", -1f, -1f)
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(100)
        val engine = DictionaryEngine.shared(h.service)
        engine.resetPersonalForTest()
        val beforeLearn = engine.timesUntilLearnedForTest("zorblaxe")

        startField(h, passwordInfo(), restarting = false)
        h.field.setText("")
        h.service.onText("t", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onText("h", -1f, -1f)
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(80)
        // No autocorrect ("teh " stays), no predictions, no word buffer/learning.
        assertEquals("protected field keeps literal text", "teh ", h.field.text.toString())
        assertTrue("stale/protected candidates suppressed", h.suggestions.all { it.isBlank() })
        assertEquals("no learning while protected", beforeLearn, engine.timesUntilLearnedForTest("zorblaxe"))
        assertTrue("no personal context saved while protected", engine.personalContextsEmptyForTest())

        // Cursor move, backspace and undo gesture do not replay or snapshot protected content.
        val beforeDelete = h.field.text.toString()
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(50)
        val withSpace = h.field.text.toString()
        h.service.onDelete(); h.idle(50)
        assertTrue(h.field.text.length < withSpace.length)
        val beforeUndo = h.field.text.toString()
        h.service.undoRedo(false); h.idle(80)
        assertEquals("protected undo sends nothing/replays nothing", beforeUndo, h.field.text.toString())
        val info = passwordInfo()
        h.service.onStartInput(info, true); h.service.onStartInputView(info, true); h.idle(80)
        // Same-field restart preserves the protected gate.
        assertTrue(engine.incognito)

        // New normal field restores ordinary typing, autocorrect, predictions and undo snapshots.
        h.field.setText("")
        startField(h, normalInfo(), restarting = false)
        assertFalse(engine.incognito)
        h.service.onText("h", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onText("l", -1f, -1f); h.idle(60)
        assertTrue("predictions return in normal field", h.suggestions.any { it.isNotBlank() })
        startField(h, normalInfo(), restarting = false)
        h.field.setText("")
        assertTrue("autocorrect setting", h.prefs.autocorrectEnabled)
        h.service.onText("t", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onText("h", -1f, -1f)
        h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(120)
        assertEquals("autocorrect works again: '${h.field.text}'", "The ", h.field.text.toString())
        // Learning works again in the normal field.
        repeat(2) { h.service.onText("z", -1f, -1f); h.service.onText("o", -1f, -1f); h.service.onText("r", -1f, -1f); h.service.onText("b", -1f, -1f); h.service.onText("l", -1f, -1f); h.service.onText("a", -1f, -1f); h.service.onText("x", -1f, -1f); h.service.onText("e", -1f, -1f); h.service.onKey(h.keyOf(KeyType.SPACE)); h.idle(40) }
        assertTrue("learning resumes after leaving protection", engine.timesUntilLearnedForTest("zorblaxe") < beforeLearn)
    }

    @Test fun postSecretGateIsSetBeforeCodeDispatchAndClearedInNextNormalField() {
        val h = harness()
        val engine = DictionaryEngine.shared(h.service)
        assertFalse(engine.incognito)
        val r = rec!!
        var engineStateDuringCommit = false
        r.onCommit = { engineStateDuringCommit = engine.incognito }
        putClip(h, "482913")
        assertTrue(h.pasteChip.hasOfferForTest())
        tapChip(h)
        assertEquals(listOf("482913"), r.commits)
        assertTrue("learning gate set BEFORE dispatch", engineStateDuringCommit)
        assertTrue("gate stays after code paste", engine.incognito)
        // Same-field restart preserves the post-secret gate even with a normal EditorInfo.
        startField(h, normalInfo(), restarting = true)
        assertTrue("restarting=true preserves gate", engine.incognito)
        // A new field resets the gate and restores learning.
        startField(h, normalInfo(), restarting = false)
        assertFalse("new normal field restores ordinary behavior", engine.incognito)
    }

    @Test fun redactedPasteSetsGateBeforeEditorPasteAndKeepsEditHistoryClean() {
        val h = harness { swipeUndoRedo = true }
        h.reportSelectionChanges()
        val engine = DictionaryEngine.shared(h.service)
        val r = rec!!
        var gatedDuringAction = false
        r.onAction = { gatedDuringAction = engine.incognito }
        putClip(h, "marked-private", sensitive = true)
        assertTrue(h.service.quickPasteRedactedForTest())
        tapChip(h)
        assertEquals(listOf(android.R.id.paste), r.actions)
        assertTrue("gate set before editor paste dispatch", gatedDuringAction)
        assertTrue(engine.incognito)
        assertTrue(h.service.quickPasteForTest() == null)
    }

    @Test fun maskedFieldCopyNeverSavedEvenWithAutoSuggestOffAndLeavingMaskDoesNotRestorePreview() {
        val h = harness { clipboardAutoSuggest = false }
        startField(h, passwordInfo(), restarting = false)
        val secret = "private-first-seen"
        putClip(h, secret)
        assertEquals(0, helper(h).payloadReads)
        assertTrue(org.iosclone.keyboard.clipboard.ClipboardDatabase(app).getAllClips().none { it.text == secret })
        assertNull(h.service.quickPasteForTest())
        // Later normal field with auto-suggest on: same copy stays redacted, never imported at >121s.
        h.prefs.clipboardAutoSuggest = true
        startField(h, normalInfo(), restarting = false)
        helper(h).refresh(); h.idle(50)
        val state = helper(h).snapshot()
        if (state is ClipState.Offer) {
            assertEquals(org.iosclone.keyboard.clipboard.ClipKind.REDACTED, state.kind)
            assertNull(state.preview)
        }
        assertTrue(org.iosclone.keyboard.clipboard.ClipboardDatabase(app).getAllClips().none { it.text == secret })
    }

    @Test fun translateAndWritingToolsAreBlockedWhenProtectedAndTranslateCanPasteIsMetadataOnly() {
        val h = harness { translationEnabled = true; writingToolsEnabled = true }
        h.service.translator = object : org.iosclone.keyboard.translate.KeyboardTranslator {
            override suspend fun prepare(from: String, to: String) {}
            override suspend fun translate(text: String, from: String, to: String) = "[$to] $text"
        }
        // Normal field: metadata-only Paste availability + explicit verified read.
        val cm = app.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("t", "Hola amigo")
        cm.setPrimaryClip(clip)
        setTimestamp(cm.primaryClipDescription!!, System.currentTimeMillis() - 1000)
        helper(h).resetCountersForTest()
        h.service.startTranslate(); h.settle()
        val panel = h.service.translatePanelForTest()!!
        assertTrue("Paste offered from metadata only", panel.pasteShownForTest())
        assertEquals("no payload read on redraw/canPaste", 0, helper(h).payloadReads)
        panel.onPaste!!.invoke(); h.settle()
        assertEquals("Hola amigo", panel.sourceText)
        assertEquals("explicit Paste reads once", 1, helper(h).payloadReads)
        h.service.endTranslate(); h.settle()
        // Sensitive clip: metadata refuses explicit paste without payload read.
        val sensitive = ClipData.newPlainText("t", "secret")
        sensitive.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(sensitive)
        setTimestamp(cm.primaryClipDescription!!, System.currentTimeMillis() - 1000)
        helper(h).resetCountersForTest()
        h.service.startTranslate(); h.settle()
        val panel2 = h.service.translatePanelForTest()!!
        assertFalse("sensitive clip not offered to Translate", panel2.pasteShownForTest())
        panel2.onPaste!!.invoke(); h.settle()
        assertEquals("", panel2.sourceText)
        assertEquals("sensitive Translate paste never reads payload", 0, helper(h).payloadReads)
        h.service.endTranslate(); h.settle()

        // Protected field: Translate and Writing Tools refuse to open.
        startField(h, passwordInfo(), restarting = false)
        h.service.startTranslate(); h.settle()
        assertFalse("Translate blocked on protected field", h.service.isTranslateActive())
        h.service.openWritingToolsForTest(); h.settle()
        assertNull("Writing Tools not opened on protected field", h.service.writingToolsViewForTest())
        // Metadata-only canPaste is false while masked.
        assertFalse(helper(h).canPasteForTranslate())
        assertNull(helper(h).readForTranslate(5000))
    }
}
