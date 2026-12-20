package org.iosclone.keyboard.ui

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.iosclone.keyboard.emoji.ZFontAutomator
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.settings.FirstRun
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.Packs
import org.iosclone.keyboard.settings.DownloadedPacks
import org.iosclone.keyboard.dictionary.DictionaryEngine
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import org.iosclone.keyboard.settings.ui.IOSSettingsScreen
import org.iosclone.keyboard.settings.ui.IOSSettingsTheme
import org.iosclone.keyboard.settings.ui.SetupChoice
import org.iosclone.keyboard.settings.ui.SetupSheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

/**
 * 1.6.0 tiny APK: optional parts are downloads (checked by SHA-256), new installs get the
 * setup card, updates from 1.5.x get back what they had, and the zFont flow is fixed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class TinyApkTest {
    @get:Rule val compose = createComposeRule()
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val repoPacks = System.getProperty("packs.dir")!!
    private val fetched = ArrayList<String>()

    @Before fun noPacksYet() {
        ctx.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        // Like a fresh phone: nothing downloaded, packs come from the "network" (the repo files).
        System.clearProperty("packs.dir")
        File(ctx.filesDir, "packs").deleteRecursively()
        Packs.fetchForTest = { path -> fetched += path; File(repoPacks, path).takeIf { it.isFile }?.readBytes() }
        org.iosclone.keyboard.emoji.EmojiTextView.reset()
    }

    @After fun restore() {
        System.setProperty("packs.dir", repoPacks)
        Packs.fetchForTest = null
        org.iosclone.keyboard.emoji.EmojiTextView.reset()
        org.iosclone.keyboard.i18n.I18n.load(ctx, "en")
    }

    private fun idle(ms: Long = 50) = Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!cond() && System.currentTimeMillis() < end) { Thread.sleep(20); idle() }
        assertTrue(what, cond())
    }

    @Test fun apkHasNoOptionalFiles() {
        val assets = ctx.assets.list("dictionaries")!!.toList()
        assertTrue("only English is built in: $assets", assets.all { it.startsWith("en_") })
        assertTrue(ctx.assets.list("fonts").isNullOrEmpty())
        assertFalse(Packs.isAvailable(ctx, Packs.EMOJI_FONT))
        assertTrue(Packs.isPack(ctx, "dictionaries/de_words.txt"))
    }

    @Test fun downloadIsCheckedBySha256() {
        Packs.fetchForTest = { "not the real file".toByteArray() }
        assertFalse(Packs.downloadNow(ctx, "dictionaries/de_words.txt"))
        assertNull(Packs.file(ctx, "dictionaries/de_words.txt"))
        Packs.fetchForTest = { p -> File(repoPacks, p).readBytes() }
        assertTrue(Packs.downloadNow(ctx, "dictionaries/de_words.txt"))
        assertNotNull(Packs.file(ctx, "dictionaries/de_words.txt"))
    }

    @Test fun staleLocalPackIsReplacedWhenTheBundledIndexChanges() {
        // A newer app version ships a changed pack: the old cached file has a different size
        // than the index entry, so it must be ignored, removed and downloaded again.
        val f = File(ctx.filesDir, "packs/dictionaries/de_words.txt")
        f.parentFile!!.mkdirs()
        f.writeText("an older cached pack")
        assertNull(Packs.file(ctx, "dictionaries/de_words.txt"))
        assertFalse("stale local pack removed", f.exists())
        assertTrue(Packs.downloadNow(ctx, "dictionaries/de_words.txt"))
        assertNotNull("fresh pack downloaded", Packs.file(ctx, "dictionaries/de_words.txt"))
        assertEquals(Packs.index(ctx)["dictionaries/de_words.txt"]!!.size, f.length())
    }

    @Test fun switchingLanguage_locksKeyboardWhileDownloading_thenTypes() {
        // Slow "network": hold the download until the test lets it go.
        val gate = java.util.concurrent.CountDownLatch(1)
        Packs.fetchForTest = { path -> gate.await(); fetched += path; File(repoPacks, path).readBytes() }
        val h = TypingHarness { enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.SPANISH) }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertFalse("English: no download", h.service.languageOverlayForTest()!!.isShowing)
        assertTrue("other languages don't download until switched to", fetched.isEmpty())
        h.tapKey(h.keyboard.layout!!.barLeftKeyDefinition); h.settle()
        val o = h.service.languageOverlayForTest()!!
        assertTrue("Downloading card shown", o.isShowing)
        assertTrue(o.titleText, o.titleText.startsWith("Downloading"))
        // Keys can't be typed on, Back doesn't close it.
        val before = h.text
        val q = h.keyLabeled("q")
        val down = android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, q.bounds.centerX(), q.bounds.centerY() + h.strip.height, 0)
        h.root.dispatchTouchEvent(down)
        h.root.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 50, android.view.MotionEvent.ACTION_UP, q.bounds.centerX(), q.bounds.centerY() + h.strip.height, 0))
        h.idle(100)
        assertEquals("nothing typed while downloading", before, h.text)
        assertTrue("Back is held", h.service.onKeyDown(android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK)))
        gate.countDown()
        waitFor("card goes away") { !o.isShowing }
        waitFor("Spanish dictionary loaded") { h.service.dictionaryReadyForTest() }
        h.settle()
        assertEquals(setOf("dictionaries/es_words.txt", "dictionaries/es_ngrams.txt"), fetched.toSet())
        h.tapType("gracias "); h.idle(200)
        assertTrue(h.text, h.text.lowercase().endsWith("gracias "))
        val next = h.suggestions
        assertTrue("Spanish predictions: $next", next.any { it.isNotBlank() })
    }

    @Test fun failedDownload_offersRetryAndPreviousLanguage() {
        Packs.fetchForTest = { null }
        val h = TypingHarness { enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.QWERTZ) }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.tapKey(h.keyboard.layout!!.barLeftKeyDefinition); h.settle()
        val o = h.service.languageOverlayForTest()!!
        waitFor("shows failure") { o.failed }
        assertFalse("Back works again after a failure", h.service.onKeyDown(android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK)) && o.isShowing && !o.failed)
        // Try Again with the network back: works.
        Packs.fetchForTest = { p -> File(repoPacks, p).readBytes() }
        o.onRetry!!.invoke()
        waitFor("German downloaded") { !o.isShowing }
        // And "Use English" path: fail Spanish, go back.
        Packs.fetchForTest = { null }   // Spanish never downloaded; German stays on the phone
        h.service.onLanguageSelected(LanguageLayout.SPANISH)
        waitFor("fails") { o.failed }
        o.onUsePrevious!!.invoke(); h.settle()
        assertFalse(o.isShowing)
        assertEquals(LanguageLayout.QWERTZ, h.keyboard.layout!!.language)
    }

    @Test fun freshInstall_setupCardDecides() {
        val prefs = KeyboardPreferences(ctx)
        assertEquals(FirstRun.FRESH, FirstRun.decide(ctx, prefs))
        assertTrue(FirstRun.needsSetup(prefs))
        prefs.enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.QWERTZ)
        var result: Boolean? = null
        FirstRun.applySetup(ctx, prefs, iosEmoji = true, wordLists = false, translate = false) { result = it }
        waitFor("setup downloads finished") { result != null }
        assertEquals(true, result)
        assertNotNull(Packs.file(ctx, Packs.EMOJI_FONT))
        assertNull("German waits until switched to", Packs.file(ctx, "dictionaries/de_words.txt"))
        assertFalse(FirstRun.needsSetup(prefs))
        // Skip downloads nothing.
        ctx.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "packs").deleteRecursively(); fetched.clear()
        val p2 = KeyboardPreferences(ctx); FirstRun.decide(ctx, p2)
        FirstRun.applySetup(ctx, p2, iosEmoji = false, wordLists = false, translate = false)
        idle(200)
        assertTrue(fetched.isEmpty())
        assertFalse(p2.iosEmojiFont)
    }

    @Test fun updateFrom158_keepsSetup_noCard_wordListsComeBack() {
        val prefs = KeyboardPreferences(ctx)
        // A 1.5.8 install: settings exist already.
        prefs.enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.AZERTY)
        prefs.soundEnabled = false
        assertEquals(FirstRun.UPGRADE, FirstRun.decide(ctx, prefs))
        assertFalse(FirstRun.needsSetup(prefs))
        FirstRun.restoreAfterUpdate(ctx, prefs)
        idle(300)
        assertTrue("language data waits until the language is used", fetched.none { it.startsWith("dictionaries/") })
        assertFalse("settings untouched", prefs.soundEnabled)
        assertTrue("iOS emoji stays on", prefs.iosEmojiFont)
    }

    @Test fun setupCard_tapsAndAnswers() {
        var answer: List<Boolean>? = null
        compose.setContent {
            IOSSettingsTheme {
                SetupSheet(listOf(SetupChoice("iOS Emoji", "22 MB", true), SetupChoice("Translate", "later", false)),
                    onContinue = { answer = it }, onSkip = { answer = emptyList() })
            }
        }
        compose.onNodeWithText("Set Up iOS Keyboard").assertExists()
        compose.onNodeWithText("Translate").performClick()
        compose.onNodeWithText("iOS Emoji").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        assertEquals(listOf(false, true), answer)
    }

    @Test fun zFont_rightPackage_andFlow() {
        assertEquals("com.htetznaing.zfont2", ZFontAutomator.ZFONT_PACKAGE)
        assertEquals(ZFontAutomator.ApplyResult.NEEDS_FONT, ZFontAutomator.apply(ctx))
        assertTrue(Packs.downloadNow(ctx, Packs.EMOJI_FONT))
        assertEquals(ZFontAutomator.ApplyResult.NEEDS_ZFONT, ZFontAutomator.apply(ctx))
        // Same font both sides = "already iOS emoji" (nothing would be changed).
        val ios = android.graphics.Typeface.createFromFile(Packs.file(ctx, Packs.EMOJI_FONT)!!)
        assertEquals(1.0, ZFontAutomator.similarity("😀", ios, ios), 0.0001)
        // FileProvider caches its folders per process; Robolectric gives each test new
        // folders, so drop what an earlier test cached (the real app has one set).
        runCatching { androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() } }
        // zFont installed: the font is handed to it.
        val pm = Shadows.shadowOf(ctx.packageManager)
        pm.installPackage(android.content.pm.PackageInfo().apply { packageName = ZFontAutomator.ZFONT_PACKAGE })
        val r = ZFontAutomator.apply(ctx)
        assertTrue("$r", r == ZFontAutomator.ApplyResult.OPENED_ZFONT || r == ZFontAutomator.ApplyResult.ALREADY_IOS)
    }

    @Test fun settings_iosEmojiToggleDownloadsFont() {
        val prefs = KeyboardPreferences(ctx)
        prefs.iosEmojiFont = false
        org.iosclone.keyboard.i18n.I18n.load(ctx, "en")
        compose.setContent { IOSSettingsTheme { IOSSettingsScreen(prefs) } }
        compose.waitForIdle()
        compose.inTabs("iOS Emoji in Keyboard").scrollAndTap()
        compose.waitForIdle()
        assertTrue(prefs.iosEmojiFont)
        waitFor("font downloaded from Settings") { Packs.file(ctx, Packs.EMOJI_FONT) != null }
    }

    @Test fun settings_downloadedLanguages_listAndDeleteWithConfirm() {
        val prefs = KeyboardPreferences(ctx)
        prefs.enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.QWERTZ)
        for (p in DictionaryEngine.packsFor(LanguageLayout.QWERTZ) + DictionaryEngine.packsFor(LanguageLayout.SPANISH) + Packs.EMOJI_FONT)
            assertTrue(p, Packs.downloadNow(ctx, p))
        prefs.iosEmojiFont = true
        val items = DownloadedPacks.list(ctx)
        assertEquals(listOf(LanguageLayout.SPANISH, LanguageLayout.QWERTZ, null), items.map { it.language })
        assertTrue("English is built in, never listed", items.none { it.language == LanguageLayout.QWERTY })
        org.iosclone.keyboard.i18n.I18n.load(ctx, "en")
        compose.setContent { IOSSettingsTheme { IOSSettingsScreen(prefs) } }
        compose.waitForIdle()
        compose.inTabs("Downloaded Languages").scrollAndTap()
        compose.waitForIdle()
        compose.onNodeWithText(LanguageLayout.QWERTZ.shortName).assertExists()
        compose.onNodeWithText(LanguageLayout.SPANISH.shortName).assertExists()
        // Delete German: asks first, Cancel keeps it.
        compose.onNodeWithTag("delete_QWERTZ").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Delete ${LanguageLayout.QWERTZ.shortName}?").assertExists()
        compose.onNodeWithText("Cancel").performClick(); compose.waitForIdle()
        assertNotNull("Cancel keeps it", Packs.file(ctx, "dictionaries/de_words.txt"))
        compose.onNodeWithTag("delete_QWERTZ").performClick(); compose.waitForIdle()
        compose.onAllNodesWithText("Delete").onLast().performClick(); compose.waitForIdle()
        assertNull(Packs.file(ctx, "dictionaries/de_words.txt"))
        assertNull(Packs.file(ctx, "dictionaries/de_ngrams.txt"))
        assertNotNull("other languages stay", Packs.file(ctx, "dictionaries/es_words.txt"))
        compose.onNodeWithText(LanguageLayout.QWERTZ.shortName).assertDoesNotExist()
        assertEquals("German stays a keyboard", listOf(LanguageLayout.QWERTY, LanguageLayout.QWERTZ), prefs.enabledLanguages)
        // The emoji font: deleting it switches iOS emoji off (so it doesn't come back by itself).
        compose.onNodeWithTag("delete_emoji").performClick(); compose.waitForIdle()
        compose.onAllNodesWithText("Delete").onLast().performClick(); compose.waitForIdle()
        assertNull(Packs.file(ctx, Packs.EMOJI_FONT))
        assertFalse(prefs.iosEmojiFont)
        compose.onNodeWithText("Done").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("delete_SPANISH").assertDoesNotExist()
    }

    @Test fun deletedLanguageInUse_downloadsAgainBehindTheCard() {
        for (p in DictionaryEngine.packsFor(LanguageLayout.QWERTZ)) assertTrue(Packs.downloadNow(ctx, p))
        fetched.clear()
        DownloadedPacks.delete(ctx, DownloadedPacks.list(ctx).single())
        assertTrue(DownloadedPacks.list(ctx).isEmpty())
        val h = TypingHarness { enabledLanguages = listOf(LanguageLayout.QWERTY, LanguageLayout.QWERTZ) }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        h.tapKey(h.keyboard.layout!!.barLeftKeyDefinition); h.settle()
        val o = h.service.languageOverlayForTest()!!
        waitFor("downloads again and opens") { !o.isShowing && fetched.toSet() == DictionaryEngine.packsFor(LanguageLayout.QWERTZ).toSet() }
        waitFor("German loaded") { h.service.dictionaryReadyForTest() }
        h.settle()
        h.tapType("danke "); h.idle(200)
        assertTrue(h.text, h.text.lowercase().endsWith("danke "))
    }
}
