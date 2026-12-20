package org.iosclone.keyboard.ui

import android.os.Bundle
import android.service.textservice.SpellCheckerService
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import org.iosclone.keyboard.R
import org.iosclone.keyboard.dictionary.DictionaryEngine
import org.iosclone.keyboard.dictionary.UserDictionaryDb
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.Packs
import org.iosclone.keyboard.spell.IOSSpellCheckerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/** The system spell checker apps use for red underlines. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpellCheckerTest {
    @Test fun flagsTyposAndOffersFixes() {
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        val engine = DictionaryEngine.shared(svc)
        val t = System.currentTimeMillis() + 30_000
        while (!engine.isReady && System.currentTimeMillis() < t) Thread.sleep(50)
        val session = svc.createSession()
        val m = session.javaClass.getDeclaredMethod("onCreate"); m.isAccessible = true; m.invoke(session)
        fun check(w: String) = session.onGetSuggestions(TextInfo(w), 3)
        val typo = check("recieve")
        assertTrue((typo.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0)
        assertEquals("receive", typo.getSuggestionAt(0))
        for (ok in listOf("hello", "London", "lol", "don't", "iPhone", "2024"))
            assertTrue(ok, (check(ok).suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0)
        val sentence = session.onGetSentenceSuggestionsMultiple(arrayOf(TextInfo("I recieve teh mail")), 3)[0]
        val flagged = (0 until sentence.suggestionsCount).filter { (sentence.getSuggestionsInfoAt(it).suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0 }
        assertEquals(2, flagged.size)
    }

    /** Tester: no red underlines. The keyboard on another language must not switch spell check off. */
    @Test fun worksWhileTheKeyboardIsOnAnotherLanguage() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        DictionaryEngine.shared(svc).setLanguage(org.iosclone.keyboard.layout.LanguageLayout.KOREAN)
        val session = svc.createSession()
        val m = session.javaClass.getDeclaredMethod("onCreate"); m.isAccessible = true; m.invoke(session)
        val typo = session.onGetSuggestions(TextInfo("recieve"), 3)
        val own = DictionaryEngine(svc).apply { setLanguage(org.iosclone.keyboard.layout.LanguageLayout.QWERTY) }
        val until = System.currentTimeMillis() + 60_000
        while (!own.isReady && System.currentTimeMillis() < until) Thread.sleep(25)
        assertTrue("attrs=${typo.suggestionsAttributes} knownNow=${own.isKnownWord("recieve")} learnedDb=${org.iosclone.keyboard.dictionary.UserDictionaryDb.getInstance(svc).getAllWordsForLanguage("QWERTY").filter { it.first.startsWith("reci") }}",
            (typo.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0)
        DictionaryEngine.shared(svc).setLanguage(org.iosclone.keyboard.layout.LanguageLayout.QWERTY)
    }

    /** Asked right away (dictionary still loading): it waits instead of answering "correct". */
    @Test fun firstCheckWaitsForTheDictionary() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        val session = svc.createSession()
        val m = session.javaClass.getDeclaredMethod("onCreate"); m.isAccessible = true; m.invoke(session)
        val typo = session.onGetSuggestions(TextInfo("teh"), 3)
        assertTrue((typo.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0)
    }

    @Test fun mapsEveryKeyboardLocaleToItsLayout() {
        for (layout in LanguageLayout.entries) {
            assertEquals(layout.name, layout, IOSSpellCheckerService.layoutForLocale(layout.localeCode))
            assertEquals(layout.name, layout, IOSSpellCheckerService.layoutForLocale(layout.localeCode.substringBefore('_')))
            assertEquals(layout.name, layout, IOSSpellCheckerService.layoutForLocale(layout.localeCode.replace('_', '-')))
        }
        assertEquals(LanguageLayout.CYRILLIC, IOSSpellCheckerService.layoutForLocale("ru_RU"))
        assertEquals(LanguageLayout.UKRAINIAN, IOSSpellCheckerService.layoutForLocale("uk_UA"))
        assertEquals(LanguageLayout.ARABIC, IOSSpellCheckerService.layoutForLocale("ar_EG"))
        assertEquals(LanguageLayout.QWERTY, IOSSpellCheckerService.layoutForLocale("en_GB"))
        assertEquals(LanguageLayout.NORWEGIAN, IOSSpellCheckerService.layoutForLocale("no"))
        assertEquals(LanguageLayout.KAZAKH, IOSSpellCheckerService.layoutForLocale("kk"))
        assertEquals(LanguageLayout.KAZAKH, IOSSpellCheckerService.layoutForLocale("kk_KZ"))
        assertNull(IOSSpellCheckerService.layoutForLocale(""))
        assertNull(IOSSpellCheckerService.layoutForLocale("xx_YY"))
    }

    @Test fun subtypesCoverEveryKeyboardLanguageWithLabels() {
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        val parser = svc.resources.getXml(R.xml.spellchecker)
        val subtypes = LinkedHashMap<String, String>()
        val ns = "http://schemas.android.com/apk/res/android"
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "subtype") {
                val locale = parser.getAttributeValue(ns, "subtypeLocale") ?: continue
                val labelRes = parser.getAttributeResourceValue(ns, "label", 0)
                val label = if (labelRes != 0) svc.getString(labelRes) else parser.getAttributeValue(ns, "label").orEmpty()
                subtypes[locale] = label
            }
        }
        for (layout in LanguageLayout.entries) {
            assertTrue("Missing subtype for ${layout.localeCode}", subtypes.containsKey(layout.localeCode))
            assertEquals(layout, IOSSpellCheckerService.layoutForLocale(layout.localeCode))
        }
        assertTrue("Missing en_GB", subtypes.containsKey("en_GB"))
        assertEquals("Russian label", "Russian (Русский)", subtypes["ru_RU"])
        assertEquals(subtypes.size, subtypes.values.toSet().size)
        for ((locale, label) in subtypes)
            assertTrue("$locale has no useful label: $label", label.isNotBlank() && label != "iOS Keyboard")
    }

    @Test fun checksRussianWithTheRussianDictionaryAndLearnedWords() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        // A word the user taught the keyboard while typing in Russian (not in ru_words.txt).
        UserDictionaryDb.getInstance(svc).insertOrIncrementWord("корректные", LanguageLayout.CYRILLIC.name)
        val session = sessionFor(svc, "ru_RU")
        fun check(w: String) = session.onGetSuggestions(TextInfo(w), 3)
        for (ok in listOf("Я", "пишу", "корректные", "слова", "на", "русском", "языке"))
            assertTrue(ok, (check(ok).suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0)
        val typo = check("превет")
        assertTrue("Russian typo attrs=${typo.suggestionsAttributes}",
            (typo.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0)
        val fixes = (0 until typo.suggestionsCount).map { typo.getSuggestionAt(it) }
        assertTrue("fixes=$fixes", fixes.contains("привет"))
        val sentence = session.onGetSentenceSuggestionsMultiple(arrayOf(TextInfo("Я пишу превет слова")), 3)[0]
        val flagged = (0 until sentence.suggestionsCount).map { sentence.getSuggestionsInfoAt(it) }
            .count { (it.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0 }
        assertEquals(1, flagged)
    }

    @Test fun doesNotFlagLanguagesWithoutADictionaryOrUnknownLocale() {
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        for (locale in listOf("hi_IN", "th_TH", "zh_CN", "ja_JP", "ko_KR", "xx_YY")) {
            val session = sessionFor(svc, locale)
            for (w in listOf("नमस्ते", "สวัสดี", "你好", "こんにちは", "안녕하세요", "recieve", "hello")) {
                val info = session.onGetSuggestions(TextInfo(w), 3)
                assertTrue("$locale $w attrs=${info.suggestionsAttributes}",
                    (info.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0)
            }
        }
    }


    private val screenshotRussianWords = listOf(
        "меня", "до", "сих", "пор", "показываются", "красные", "андерлайны", "под",
        "русским", "текстом", "приложении"
    )

    private fun isTypo(info: SuggestionsInfo) =
        (info.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0

    /** en_US app session, Russian keyboard active/enabled: Cyrillic words use Russian, English uses English. */
    @Test fun enUsSessionWithRussianKeyboardChecksCyrillicInRussian() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        val prefs = KeyboardPreferences(svc)
        prefs.activeLanguage = LanguageLayout.CYRILLIC
        prefs.enabledLanguages = listOf(LanguageLayout.CYRILLIC, LanguageLayout.QWERTY)
        val session = sessionFor(svc, "en_US")
        fun check(w: String) = session.onGetSuggestions(TextInfo(w), 3)
        for (w in screenshotRussianWords) {
            val info = check(w)
            assertTrue("$w attrs=${info.suggestionsAttributes}",
                (info.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0)
        }
        val typo = check("превет")
        assertTrue("Russian typo attrs=${typo.suggestionsAttributes}", isTypo(typo))
        val fixes = (0 until typo.suggestionsCount).map { typo.getSuggestionAt(it) }
        assertTrue("fixes=$fixes", fixes.contains("привет"))
        val english = check("recieve")
        assertTrue("English typo attrs=${english.suggestionsAttributes}", isTypo(english))
        assertEquals("receive", english.getSuggestionAt(0))
        val sentence = session.onGetSentenceSuggestionsMultiple(
            arrayOf(TextInfo("у меня до сих пор показываются красные андерлайны под русским текстом в приложении")), 3
        )[0]
        val flagged = (0 until sentence.suggestionsCount).count {
            isTypo(sentence.getSuggestionsInfoAt(it))
        }
        assertEquals("no false red underlines in Russian sentence", 0, flagged)
    }

    /** en_US app session with only an active Russian keyboard (enabled_languages never stored). */
    @Test fun enUsSessionUsesActiveRussianKeyboardWhenEnabledListIsUnset() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        svc.getSharedPreferences("ios_keyboard_prefs", android.content.Context.MODE_PRIVATE).edit()
            .remove("enabled_languages").putString("active_language", LanguageLayout.CYRILLIC.name).commit()
        val session = sessionFor(svc, "en_US")
        fun check(w: String) = session.onGetSuggestions(TextInfo(w), 3)
        for (w in screenshotRussianWords) {
            val info = check(w)
            assertTrue("$w attrs=${info.suggestionsAttributes}",
                (info.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0)
        }
        val typo = check("превет")
        assertTrue("Russian typo attrs=${typo.suggestionsAttributes}", isTypo(typo))
        val fixes = (0 until typo.suggestionsCount).map { typo.getSuggestionAt(it) }
        assertTrue("fixes=$fixes", fixes.contains("привет"))
    }

    /** Missing Cyrillic word-list pack: accept the word, never fall back to English and flag it. */
    @Test fun missingCyrillicPackFailsSafeInsteadOfUsingEnglish() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        val prefs = KeyboardPreferences(svc)
        prefs.activeLanguage = LanguageLayout.CYRILLIC
        prefs.enabledLanguages = listOf(LanguageLayout.CYRILLIC, LanguageLayout.QWERTY)
        Packs.unavailablePathsForTest = setOf("dictionaries/ru_words.txt")
        try {
            val session = sessionFor(svc, "en_US")
            for (w in listOf("меня", "привет", "превет")) {
                val info = session.onGetSuggestions(TextInfo(w), 3)
                assertTrue("$w attrs=${info.suggestionsAttributes}",
                    (info.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0)
            }
        } finally {
            Packs.unavailablePathsForTest = emptySet()
        }
    }

    /** A word list is enough: the *_ngrams.txt pack is not required for spell checking. */
    @Test fun wordListPackIsEnoughWithoutNgramsPack() {
        IOSSpellCheckerService.loadWaitMs = 90_000
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        val prefs = KeyboardPreferences(svc)
        prefs.activeLanguage = LanguageLayout.CYRILLIC
        prefs.enabledLanguages = listOf(LanguageLayout.CYRILLIC, LanguageLayout.QWERTY)
        Packs.unavailablePathsForTest = setOf("dictionaries/ru_ngrams.txt")
        try {
            val session = sessionFor(svc, "en_US")
            fun check(w: String) = session.onGetSuggestions(TextInfo(w), 3)
            for (w in listOf("меня", "русским", "текстом"))
                assertTrue(w, !isTypo(check(w)))
            val typo = check("превет")
            assertTrue("Russian typo attrs=${typo.suggestionsAttributes}", isTypo(typo))
            val fixes = (0 until typo.suggestionsCount).map { typo.getSuggestionAt(it) }
            assertTrue("fixes=$fixes", fixes.contains("привет"))
        } finally {
            Packs.unavailablePathsForTest = emptySet()
        }
    }

    /** Creates a real session bound to [locale] (the framework's InternalISpellCheckerSession is hidden from the SDK). */
    private fun sessionFor(svc: IOSSpellCheckerService, locale: String): SpellCheckerService.Session {
        val session = svc.createSession()
        val internal = Class.forName("android.service.textservice.SpellCheckerService\$InternalISpellCheckerSession")
        val listener = Class.forName("com.android.internal.textservice.ISpellCheckerSessionListener")
        val ctor = internal.getConstructor(
            String::class.java, listener, Bundle::class.java, SpellCheckerService.Session::class.java, Int::class.javaPrimitiveType
        )
        ctor.newInstance(locale, null, null, session, 0)
        val m = session.javaClass.getDeclaredMethod("onCreate")
        m.isAccessible = true
        m.invoke(session)
        return session
    }
}
