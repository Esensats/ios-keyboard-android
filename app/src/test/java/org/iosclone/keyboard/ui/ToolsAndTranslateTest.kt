package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.translate.TranslateChunks
import org.iosclone.keyboard.view.ToolsBar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 1.6.0: the ⋮ Tools key (opt-in), Translate's Paste, and long text in Translate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ToolsAndTranslateTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun clean() {
        ctx.getSharedPreferences("ios_keyboard_prefs", 0).edit().clear().commit()
        ToolsBar.dismissAll()
        ToolsBar.savedFraction = null
    }
    @After fun close() = ToolsBar.dismissAll()

    private fun rowTypes(h: TypingHarness) = h.keyboard.layout!!.rows.last().map { it.keyType }

    @Test fun toolsKey_offByDefault_nothingChanges() {
        val h = TypingHarness { keysBelowKeyboard = false; enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.SPANISH) }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertFalse(h.keyboard.layout!!.micIsTools)
        assertTrue("globe stays in the row", KeyType.GLOBE in rowTypes(h))
        assertTrue("emoji stays in the row", KeyType.EMOJI in rowTypes(h))
    }

    @Test fun toolsKey_needsKeysBelowOff() {
        val h = TypingHarness { toolsKey = true; keysBelowKeyboard = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertFalse(h.keyboard.layout!!.micIsTools)
        assertEquals(KeyType.EMOJI, h.keyboard.layout!!.barLeftKey)
    }

    @Test fun toolsKey_oneKeyOpensBar_andEachToolWorks() {
        val h = TypingHarness {
            toolsKey = true; keysBelowKeyboard = false; translationEnabled = true; dictationEnabled = true
            enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.SPANISH)
        }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val l = h.keyboard.layout!!
        assertTrue(l.micIsTools)
        val row = rowTypes(h)
        assertFalse("no globe in the row: $row", KeyType.GLOBE in row)
        assertFalse("no emoji in the row: $row", KeyType.EMOJI in row)
        assertEquals("one ⋮ key", 1, row.count { it == KeyType.DICTATION })

        // Real tap on ⋮: the bar lists every tool.
        h.tapKey(h.keyOf(KeyType.DICTATION)); h.settle()
        val bar = ToolsBar.lastForTest()!!
        assertTrue(bar.isShowing)
        assertEquals(listOf("Next Keyboard", "Emoji", "Dictation", "Translate", "Clipboard", "Floating Keyboard", "Keyboard Settings…"), bar.descriptionsForTest())

        // Each icon is a real button in the bar: tap them through their views.
        fun tapTool(name: String) {
            h.tapKey(h.keyOf(KeyType.DICTATION)); h.settle()
            val content = ToolsBar.lastForTest()!!.popupForTest()!!.contentView as android.view.ViewGroup
            val v = (0 until content.childCount).map { content.getChildAt(it) }.first { it.contentDescription == name }
            v.performClick(); h.settle()
        }
        ToolsBar.dismissAll()
        tapTool("Next Keyboard")
        assertEquals(LanguageLayout.SPANISH, h.keyboard.layout!!.language)
        assertFalse("bar closes after a tool", ToolsBar.lastForTest()?.isShowing == true)

        tapTool("Translate")
        assertEquals(View.VISIBLE, h.service.translatePanelForTest()?.visibility)
        tapTool("Translate")
        assertTrue(h.service.translatePanelForTest()?.visibility != View.VISIBLE)

        tapTool("Emoji")
        assertTrue("emoji page open", h.service.emojiPickerForTest()?.visibility == View.VISIBLE)
    }

    /** 1.6.1: the bar is a horizontal row inside the keyboard (it covered WhatsApp's text field), and it can be dragged. */
    @Test fun toolsBar_horizontal_insideKeyboard_draggable() {
        val h = TypingHarness {
            toolsKey = true; keysBelowKeyboard = false; translationEnabled = true; dictationEnabled = true
            enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.SPANISH)
        }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.tapKey(h.keyOf(KeyType.DICTATION)); h.settle()
        val bar = ToolsBar.lastForTest()!!
        val p = bar.popupForTest()!!
        assertTrue("wider than tall: ${p.width}x${p.height}", p.width > p.height * 3)
        val r = IntArray(2); h.root.getLocationInWindow(r)
        fun inside() {
            val (x, y) = bar.positionForTest()
            assertTrue("x=$x w=${p.width} root=${r[0]}+${h.root.width}", x >= r[0] && x + p.width <= r[0] + h.root.width)
            assertTrue("y=$y h=${p.height} root=${r[1]}+${h.root.height}", y >= r[1] && y + p.height <= r[1] + h.root.height)
        }
        inside()
        // Starts at the top of the keyboard, over the prediction bar.
        assertTrue(bar.positionForTest().second - r[1] < h.strip.height)
        // Every icon fits (none cut off).
        val content = p.contentView as android.view.ViewGroup
        assertEquals(7, content.childCount)
        // Drag: it moves, stays inside the keyboard, and opens there next time.
        val before = bar.positionForTest()
        bar.dragBy(0, 10_000); inside()
        assertTrue(bar.positionForTest().second > before.second)
        bar.dragBy(-10_000, 0); inside()
        val moved = bar.positionForTest()
        ToolsBar.dismissAll()
        h.tapKey(h.keyOf(KeyType.DICTATION)); h.settle()
        assertEquals(moved, ToolsBar.lastForTest()!!.positionForTest())
        // A real finger drag on the bar moves it too, and taps still reach the icons.
        val b2 = ToolsBar.lastForTest()!!
        val c2 = b2.popupForTest()!!.contentView
        val start = b2.positionForTest()
        fun ev(a: Int, x: Float, y: Float) = android.view.MotionEvent.obtain(0, 0, a, x, y, 0).also { it.setLocation(x, y) }
        c2.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, 20f, 20f))
        for (i in 1..10) c2.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, 20f + i * 10, 20f - i * 10))
        c2.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, 120f, -80f))
        assertTrue("dragged ${start} -> ${b2.positionForTest()}", b2.positionForTest() != start)
        assertTrue("a drag doesn't open a tool", b2.isShowing)
    }

    @Test fun translate_pasteFillsTheCard() {
        val h = TypingHarness { translationEnabled = true }
        h.service.translator = object : org.iosclone.keyboard.translate.KeyboardTranslator {
            override suspend fun prepare(from: String, to: String) {}
            override suspend fun translate(text: String, from: String, to: String) = "[$to] $text"
        }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("t", "Hola amigo. ¿Cómo estás?"))
        // Robolectric stamps clips with uptime; set a plausible wall-clock timestamp.
        try {
            java.lang.Long::class.java
            val clazz: Class<*> = android.content.ClipDescription::class.java
            try {
                clazz.getMethod("setTimestamp", java.lang.Long.TYPE).invoke(cm.primaryClipDescription!!, System.currentTimeMillis())
            } catch (_: Exception) {
                val f = clazz.getDeclaredField("mTimeStamp").apply { isAccessible = true }
                f.setLong(cm.primaryClipDescription!!, System.currentTimeMillis())
            }
        } catch (_: Exception) {}
        val helperField = org.iosclone.keyboard.service.IOSInputMethodService::class.java.getDeclaredField("clipboardHelper").apply { isAccessible = true }
        (helperField.get(h.service) as org.iosclone.keyboard.clipboard.ClipboardManagerHelper).onClipboardChangedForTest()
        h.idle(100)
        h.service.startTranslate(); h.settle()
        val panel = h.service.translatePanelForTest()!!
        assertTrue("Paste offered while empty", panel.pasteShownForTest())
        panel.onPaste!!.invoke(); h.settle()
        assertEquals("Hola amigo. ¿Cómo estás?", panel.sourceText)
        assertTrue(panel.translationText, panel.translationText.endsWith("Hola amigo. ¿Cómo estás?"))
        assertFalse("Paste hides once there's text", panel.pasteShownForTest())
    }

    @Test fun longText_splitsAtSentences_andLosesNothing() {
        val para = "El verano pasado viajamos por el norte de España durante tres semanas. Visitamos pueblos pequeños en las montañas, " +
            "comimos en restaurantes familiares y conocimos a mucha gente amable. Cada mañana caminábamos por la playa antes del desayuno! " +
            "¿Por la tarde leíamos en la terraza? Fue el mejor viaje de nuestra vida…"
        val text = (para + "\n\n").repeat(6) + "Una frase sin punto final " + "muy larga ".repeat(80)
        val chunks = TranslateChunks.split(text)
        // Put back together, the pieces are exactly the original text.
        assertEquals(text, chunks.joinToString("") { it.first + it.second })
        assertTrue(chunks.toString(), chunks.all { it.first.length <= TranslateChunks.MAX_CHARS })
        assertTrue("several pieces", chunks.size > 6)
        // Pieces end on sentence ends or line breaks where possible.
        assertTrue(chunks.filter { '\n' in it.second }.all { it.first.trimEnd().last() in ".!?…" })
        // Short text is one piece, unchanged.
        assertEquals(listOf("Hola." to ""), TranslateChunks.split("Hola."))
    }
}
