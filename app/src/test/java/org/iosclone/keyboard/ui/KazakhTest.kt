package org.iosclone.keyboard.ui

import android.content.Context
import android.os.Bundle
import android.view.MotionEvent
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import androidx.test.core.app.ApplicationProvider
import org.iosclone.keyboard.dictionary.DictionaryEngine
import org.iosclone.keyboard.dictionary.TouchPoint
import org.iosclone.keyboard.dictionary.UserDictionaryDb
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardLayout
import org.iosclone.keyboard.layout.KeyboardLayoutFactory
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.layout.LayoutVariant
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.spell.IOSSpellCheckerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Kazakh (kk-KZ): layouts, dictionary, multilingual RU/KZ typing, glide and spell checking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KazakhTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val kazakhLetters = "әіңғүұқөһабвгдеёжзийклмнопрстуфхцчшщъыьэюя"

    private fun engine(lang: LanguageLayout, secondary: List<LanguageLayout> = emptyList()): DictionaryEngine {
        val e = DictionaryEngine(ctx)
        e.setLanguage(lang)
        if (secondary.isNotEmpty()) e.setSecondaryLanguages(secondary)
        val t = System.currentTimeMillis() + 60_000
        while (!e.isReady && System.currentTimeMillis() < t) Thread.sleep(50)
        assertTrue("$lang dictionary loaded", e.isReady)
        if (secondary.isNotEmpty()) {
            val t2 = System.currentTimeMillis() + 30_000
            while (secondary.any { !e.isSecondaryLoaded(it) } && System.currentTimeMillis() < t2) Thread.sleep(50)
            assertTrue("secondary dictionaries loaded", secondary.all { e.isSecondaryLoaded(it) })
        }
        return e
    }

    private fun layout(variant: LayoutVariant, mode: KeyboardMode = KeyboardMode.LOWERCASE): KeyboardLayout =
        KeyboardLayoutFactory.createLayout(LanguageLayout.KAZAKH, mode, variant = variant).apply {
            measure(1179f, 900f, 3f, 60f)
        }

    private fun characters(l: KeyboardLayout): List<String> = l.rows.flatten()
        .filter { it.keyType == KeyType.CHARACTER }
        .flatMap { listOf(it.label) + it.accents }
        .filter { it.length == 1 && it[0].isLetter() }

    private fun DictionaryEngine.fix(typed: String, prev: List<String> = emptyList(), l: KeyboardLayout = layout(LayoutVariant.DEDICATED_ROW)): String? {
        val tp = typed.map { c -> l.keyMatrix[c.lowercaseChar()]?.let { TouchPoint(c, it.x, it.y) } }
        val touches = if (tp.all { it != null }) tp.filterNotNull() else null
        val r = getSuggestions(typed, prev, true, touches, if (touches != null) l.keyMatrix else null)
        return if (r.isAutocorrectCandidate) r.centerCandidate else null
    }

    // ------------------------------------------------------------------ layouts

    @Test fun bothLayoutsHaveTheSpecifiedRowsAndAll42Letters() {
        assertEquals(42, kazakhLetters.length)
        val dedicated = layout(LayoutVariant.DEDICATED_ROW)
        val compact = layout(LayoutVariant.COMPACT)
        fun rowChars(l: KeyboardLayout, i: Int) = l.rows[i].filter { it.keyType == KeyType.CHARACTER }.joinToString("") { it.label }
        assertEquals("әіңғүұқөһ", rowChars(dedicated, 0))
        assertEquals("йцукенгшщзх", rowChars(dedicated, 1))
        assertEquals("фывапролджэ", rowChars(dedicated, 2))
        assertEquals("ячсмитьбю", rowChars(dedicated, 3))
        assertEquals(5, dedicated.rows.size)
        assertEquals("йцукенгшщзх", rowChars(compact, 0))
        assertEquals("фывапролджэ", rowChars(compact, 1))
        assertEquals("ячсмитьбю", rowChars(compact, 2))
        assertEquals(4, compact.rows.size)
        // Long-press alternatives (ё on е, ъ on ь; Kazakh letters on their parent keys in compact).
        fun accents(l: KeyboardLayout, key: String) = l.rows.flatten().first { it.label == key }.accents
        assertTrue(accents(dedicated, "е").contains("ё"))
        assertTrue(accents(dedicated, "ь").contains("ъ"))
        val expected = mapOf(
            'у' to listOf("ұ", "ү"), 'к' to listOf("қ"), 'е' to listOf("ё"), 'н' to listOf("ң"), 'г' to listOf("ғ"),
            'х' to listOf("һ"), 'а' to listOf("ә"), 'о' to listOf("ө"), 'и' to listOf("і"), 'ь' to listOf("ъ")
        )
        for ((parent, kids) in expected) {
            val a = accents(compact, parent.toString())
            for (k in kids) assertTrue("'$parent' long-press offers '$k': $a", k in a)
        }
        // Both cases on both layouts: every one of the 42 letters is a key or a long-press choice.
        for (variant in listOf(LayoutVariant.DEDICATED_ROW, LayoutVariant.COMPACT)) {
            val lower = characters(layout(variant, KeyboardMode.LOWERCASE)).toSet()
            val upper = characters(layout(variant, KeyboardMode.UPPERCASE)).toSet()
            val missingLower = kazakhLetters.filter { it.toString() !in lower }
            val missingUpper = kazakhLetters.map { it.uppercase(java.util.Locale.ROOT) }.filter { it !in upper }
            assertTrue("$variant lowercase missing $missingLower", missingLower.isEmpty())
            assertTrue("$variant uppercase missing $missingUpper", missingUpper.isEmpty())
        }
        // Compact: the long-press letters map to their parent key for glide paths.
        val c = layout(LayoutVariant.COMPACT)
        for ((kid, parent) in mapOf('ә' to 'а', 'і' to 'и', 'ң' to 'н', 'ғ' to 'г', 'ү' to 'у', 'ұ' to 'у', 'қ' to 'к', 'ө' to 'о', 'һ' to 'х', 'ё' to 'е', 'ъ' to 'ь')) {
            assertEquals("key position of $kid", c.keyMatrix[parent], c.keyMatrix[kid])
        }
    }

    private var touchTime = 1_000L

    /** Long-presses [parent] on [h]'s keyboard and slides to [child] in the accent bar. */
    private fun pickByLongPress(h: TypingHarness, parent: String, child: String) {
        val kb = h.keyboard
        val strip = h.strip
        val key = kb.layout!!.rows.flatten().first { it.label.equals(parent, ignoreCase = true) }
        val x = key.bounds.centerX(); val y = key.bounds.centerY()
        fun ev(action: Int, ex: Float, ey: Float) {
            kb.dispatchTouchEvent(MotionEvent.obtain(0, touchTime, action, ex, ey, 0))
            touchTime += 16
        }
        ev(MotionEvent.ACTION_DOWN, x, y)
        h.idle(600)
        val items = key.accents
        val index = items.indexOfFirst { it.equals(child, ignoreCase = true) }
        assertTrue("$child in long-press popup of ${key.label}: $items", index >= 0)
        val sl = IntArray(2); strip.getLocationOnScreen(sl)
        val kl = IntArray(2); kb.getLocationOnScreen(kl)
        var target = -1f
        for (px in 0 until strip.width) {
            if (strip.accentIndexAtScreenX((sl[0] + px).toFloat()) == index) { target = sl[0] + px + 6f; break }
        }
        assertTrue("$child drawn in the accent bar", target >= 0)
        val localX = target - kl[0]
        ev(MotionEvent.ACTION_MOVE, localX, y - 40f)
        ev(MotionEvent.ACTION_UP, localX, y - 40f)
        h.idle(60)
    }

    @Test fun compactLayoutInputsKazakhLettersThroughLongPress() {
        val h = TypingHarness {
            enabledLanguages = listOf(LanguageLayout.KAZAKH); activeLanguage = LanguageLayout.KAZAKH
            kazakhLayoutVariant = LayoutVariant.COMPACT; autocorrectEnabled = false
        }
        h.service.onLanguageSelected(LanguageLayout.KAZAKH)
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        assertTrue("compact rows: ${h.keyboard.layout!!.rows.map { r -> r.map { it.label } }}", h.keyboard.layout!!.rows.none { r -> r.any { it.label == "ә" } })
        val pairs = listOf("а" to "ә", "и" to "і", "н" to "ң", "г" to "ғ", "у" to "ұ", "у" to "ү", "к" to "қ", "о" to "ө", "х" to "һ", "е" to "ё", "ь" to "ъ")
        for ((parent, child) in pairs) {
            val before = h.text.length
            pickByLongPress(h, parent, child)
            val now = h.text
            assertTrue("$parent → $child typed in '$now'", now.length == before + 1 && now.endsWith(child))
        }
        assertEquals(pairs.joinToString("") { it.second }, h.text)
    }

    @Test fun dedicatedLayoutTypesKazakhTextAndLayoutChoiceIsStored() {
        val prefs = KeyboardPreferences(ctx)
        assertEquals(LayoutVariant.DEDICATED_ROW, prefs.layoutVariant(LanguageLayout.KAZAKH))
        assertEquals(LayoutVariant.DEFAULT, prefs.layoutVariant(LanguageLayout.CYRILLIC))
        prefs.kazakhLayoutVariant = LayoutVariant.COMPACT
        assertEquals(LayoutVariant.COMPACT, prefs.layoutVariant(LanguageLayout.KAZAKH))
        prefs.kazakhLayoutVariant = LayoutVariant.DEDICATED_ROW
        assertEquals(LayoutVariant.DEDICATED_ROW, prefs.kazakhLayoutVariant)

        val h = TypingHarness {
            enabledLanguages = listOf(LanguageLayout.KAZAKH); activeLanguage = LanguageLayout.KAZAKH
            autocorrectEnabled = false
        }
        h.service.onLanguageSelected(LanguageLayout.KAZAKH); h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val layout = h.keyboard.layout!!
        assertEquals("әіңғүұқөһ", layout.rows[0].joinToString("") { it.label })
        h.type("сәлем")
        assertEquals("сәлем", h.text)
        // Switch to compact: the extra row goes away when the setting changes.
        h.prefs.kazakhLayoutVariant = LayoutVariant.COMPACT
        h.service.onLanguageSelected(LanguageLayout.KAZAKH); h.settle()
        val compact = h.keyboard.layout!!
        assertEquals(4, compact.rows.size)
        assertEquals("й", compact.rows[0].first().label)
        assertTrue(compact.rows.flatten().first { it.label == "у" }.accents.contains("ұ"))
    }


    @Test fun bothKazakhLayoutsFitPhonesAndTablets() {
        val d = 3f
        for (w in listOf(320f, 393f, 600f, 840f)) for (variant in LayoutVariant.entries.filter { it != LayoutVariant.DEFAULT })
            for (mode in listOf(KeyboardMode.LOWERCASE, KeyboardMode.UPPERCASE, KeyboardMode.NUMERIC, KeyboardMode.SYMBOL))
                for (numberRow in listOf(false, true)) for (split in listOf(false, true).filter { w >= 600f }) {
                    val l = KeyboardLayoutFactory.createLayout(LanguageLayout.KAZAKH, mode,
                        showNumberRow = numberRow, emojiInRow = true, split = split, variant = variant).apply {
                        measure(w * d, 320f * d, d, 20f * d)
                    }
                    val keys = l.rows.flatten()
                    for (k in keys) {
                        assertTrue("$variant $w $mode off screen $k ${k.bounds}", k.bounds.left >= -0.5f && k.bounds.right <= w * d + 0.5f)
                        assertTrue("$variant $w $mode tiny key $k", k.bounds.width() > 10f && k.bounds.height() > 10f)
                    }
                    for (i in keys.indices) for (j in i + 1 until keys.size) {
                        val a = keys[i].bounds; val b = keys[j].bounds
                        val overlap = a.left < b.right - 0.5f && b.left < a.right - 0.5f && a.top < b.bottom - 0.5f && b.top < a.bottom - 0.5f
                        assertTrue("$variant $w $mode: ${keys[i].label} overlaps ${keys[j].label}", !overlap)
                    }
                }
    }

    // ------------------------------------------------------------------ dictionary and autocorrect

    @Test fun dictionaryHasKazakhWordsAndFixesKazakhTypos() {
        val e = engine(LanguageLayout.KAZAKH)
        for (w in listOf("сәлем", "әлем", "бүгін", "жұмысқа", "барамын", "қазақ", "қазақша", "жақсы", "мектеп", "мұғалім")) {
            assertTrue("knows $w", e.isKnownWord(w))
            assertFalse("leaves $w alone", e.getSuggestions(w).isAutocorrectCandidate)
        }
        // Typos involving Kazakh-specific letters are corrected.
        assertEquals("сәлем", e.fix("салем"))
        assertEquals("бүгін", e.fix("бугин"))
        assertEquals("жұмысқа", e.fix("жумыска") ?: e.fix("жумысқа"))
        // Valid words stay valid (ambiguous forms are never aggressively replaced).
        val казак = e.getSuggestions("казак")
        assertFalse("valid word казак not force-replaced", казак.isAutocorrectCandidate)
    }

    @Test fun predictsKazakhNextWords() {
        val e = engine(LanguageLayout.KAZAKH)
        val r = e.getSuggestions("", listOf("бүгін"))
        val slots = listOf(r.leftCandidate, r.centerCandidate, r.rightCandidate).filter { it.isNotBlank() }
        assertTrue("predicts after бүгін: $slots", slots.isNotEmpty())
        assertTrue("Kazakh prediction: $slots", slots.any { it.lowercase() in setOf("мектепте", "аптаның", "жаңбыр", "күн", "қайда", "мектепке") })
        val start = e.getSuggestions("")
        assertTrue("sentence start predictions", listOf(start.leftCandidate, start.centerCandidate, start.rightCandidate).any { it.isNotBlank() })
    }

    // ------------------------------------------------------------------ multilingual RU / KZ

    @Test fun pureRussianPureKazakhAndMixedSentencesAreNotMisCorrected() {
        val ruWords = listOf("я", "пишу", "слова", "на", "русском", "языке")
        val kzWords = listOf("бүгін", "жұмысқа", "барамын", "сәлем", "қазақша", "сөйлеймін")
        val mixed = listOf("бүгін", "жұмысқа", "барамын", "потом", "позвоню")

        // Active Kazakh keyboard with Russian also enabled.
        val kz = engine(LanguageLayout.KAZAKH, listOf(LanguageLayout.CYRILLIC))
        for (sentence in listOf(ruWords, kzWords, mixed)) {
            for (i in sentence.indices) {
                val w = sentence[i]
                val prev = sentence.subList(0, i)
                assertTrue("known in RU/KZ: $w", kz.isKnownWord(w))
                val r = kz.getSuggestions(w, prev)
                assertFalse("no spurious correction of '$w' in ${sentence.joinToString(" ")}: $r", r.isAutocorrectCandidate)
            }
        }
        // And the reverse: active Russian keyboard with Kazakh also enabled.
        val ru = engine(LanguageLayout.CYRILLIC, listOf(LanguageLayout.KAZAKH))
        for (sentence in listOf(ruWords, kzWords, mixed)) {
            for (i in sentence.indices) {
                val w = sentence[i]
                val prev = sentence.subList(0, i)
                assertTrue("known in RU/KZ: $w", ru.isKnownWord(w))
                val r = ru.getSuggestions(w, prev)
                assertFalse("no spurious correction of '$w' in ${sentence.joinToString(" ")}: $r", r.isAutocorrectCandidate)
            }
        }
    }

    @Test fun sentenceLanguageDetectionUsesDictionaries() {
        val kz = engine(LanguageLayout.KAZAKH, listOf(LanguageLayout.CYRILLIC))
        // Not just Kazakh-specific letters: dictionary membership decides (all common words).
        assertEquals(LanguageLayout.CYRILLIC, kz.sentenceLanguageForTest(listOf("я", "пишу", "слова", "на", "русском", "языке")))
        assertEquals(LanguageLayout.CYRILLIC, kz.sentenceLanguageForTest(listOf("потом", "позвоню")))
        val ru = engine(LanguageLayout.CYRILLIC, listOf(LanguageLayout.KAZAKH))
        assertEquals(LanguageLayout.KAZAKH, ru.sentenceLanguageForTest(listOf("бүгін", "жұмысқа", "барамын")))
        assertEquals(LanguageLayout.KAZAKH, ru.sentenceLanguageForTest(listOf("сәлем", "әлем")))
        // No Kazakh-specific letters, but the words are not Russian: dictionaries decide.
        assertEquals(LanguageLayout.KAZAKH, ru.sentenceLanguageForTest(listOf("мектеп", "барамын")))
        // A mixed sentence does not force either language.
        assertTrue(kz.sentenceLanguageForTest(listOf("әлем", "потом", "позвоню")) in setOf(null, LanguageLayout.CYRILLIC))
    }

    @Test fun kazakhSpecificCorrectionIsNotForcedWhenIntentIsAmbiguous() {
        // "салем" is a bare (no-ә) subtitle variant; the Kazakh form is much more common and wins.
        val kz = engine(LanguageLayout.KAZAKH, listOf(LanguageLayout.CYRILLIC))
        assertEquals("сәлем", kz.fix("салем"))
        // "казак" is a real word (Russian/Kazakh): don't replace it.
        assertFalse(kz.getSuggestions("казак").isAutocorrectCandidate)
        // A Russian typo in a Russian context is fixed in Russian, not Kazakh.
        val prev = listOf("я", "пишу", "слова", "на", "русском")
        assertEquals(LanguageLayout.CYRILLIC, kz.sentenceLanguageForTest(prev))
        val until = System.currentTimeMillis() + 30_000
        while (!kz.sentenceDataReadyForTest(LanguageLayout.CYRILLIC) && System.currentTimeMillis() < until) Thread.sleep(50)
        val r = kz.getSuggestions("превет", prev)
        assertTrue("Russian typo gets a fix: $r", r.isAutocorrectCandidate && r.centerCandidate == "привет")
    }

    // ------------------------------------------------------------------ glide typing

    private fun swipe(l: KeyboardLayout, word: String): Pair<FloatArray, FloatArray> {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        val pts = word.map { c -> l.keyMatrix[c]!! }
        for (i in pts.indices) {
            val a = pts[i]; val b = pts.getOrElse(i + 1) { pts[i] }
            for (s in 0 until 8) {
                val t = s / 8f
                xs += a.x + (b.x - a.x) * t; ys += a.y + (b.y - a.y) * t
            }
        }
        return xs.toFloatArray() to ys.toFloatArray()
    }

    @Test fun glideTypingWorksOnBothKazakhLayouts() {
        val e = engine(LanguageLayout.KAZAKH)
        val dec = e.glideDecoder()!!
        for (variant in listOf(LayoutVariant.DEDICATED_ROW, LayoutVariant.COMPACT)) {
            val l = layout(variant)
            val kw = l.rows[0].first { it.keyType == KeyType.CHARACTER }.bounds.width()
            for (word in listOf("сәлем", "әлем", "бүгін", "жұмысқа", "қазақ", "жақсы")) {
                val (xs, ys) = swipe(l, word)
                val r = dec.decode(xs, ys, l.keyMatrix, kw, limit = 5)
                assertTrue("$variant $word → $r", word in r)
            }
        }
    }

    // ------------------------------------------------------------------ spell checker and personal dictionary

    @Test fun spellCheckerLocaleMappingAndMultilingualValidation() {
        assertEquals(LanguageLayout.KAZAKH, IOSSpellCheckerService.languageForLocale("kk"))
        assertEquals(LanguageLayout.KAZAKH, IOSSpellCheckerService.languageForLocale("kk_KZ"))
        assertEquals(LanguageLayout.CYRILLIC, IOSSpellCheckerService.languageForLocale("ru"))
        assertEquals(LanguageLayout.CYRILLIC, IOSSpellCheckerService.languageForLocale("ru_RU"))
        assertEquals(LanguageLayout.UKRAINIAN, IOSSpellCheckerService.languageForLocale("uk"))
        assertEquals(LanguageLayout.QWERTY, IOSSpellCheckerService.languageForLocale("en_US"))
        // The spell checker declares Kazakh and Russian subtypes with their own locale.
        val parser = ctx.resources.getXml(org.iosclone.keyboard.R.xml.spellchecker)
        val locales = ArrayList<String>()
        while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "subtype") {
                for (i in 0 until parser.attributeCount) if (parser.getAttributeName(i) == "subtypeLocale") locales += parser.getAttributeValue(i)
            }
        }
        assertTrue("spellchecker subtypes: $locales", locales.any { it.substringBefore('_') == "kk" } && locales.any { it.substringBefore('_') == "ru" })
        // Keyboard subtype declared with kk_KZ in method.xml.
        val mp = ctx.resources.getXml(org.iosclone.keyboard.R.xml.method)
        val imeLocales = ArrayList<String>()
        while (mp.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (mp.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && mp.name == "subtype") {
                for (i in 0 until mp.attributeCount) if (mp.getAttributeName(i) == "imeSubtypeLocale") imeLocales += mp.getAttributeValue(i)
            }
        }
        assertTrue("IME subtypes: $imeLocales", "kk_KZ" in imeLocales)

        KeyboardPreferences(ctx).enabledLanguages = listOf(LanguageLayout.CYRILLIC, LanguageLayout.KAZAKH)
        val svc = Robolectric.setupService(IOSSpellCheckerService::class.java)
        DictionaryEngine.shared(svc).setLanguage(LanguageLayout.QWERTY)
        val session = svc.createSession()
        // Give the session the locale Android would pass for Kazakh.
        try {
            val internalCls = Class.forName("android.service.textservice.SpellCheckerService\$InternalISpellCheckerSession")
            val ctor = internalCls.getConstructor(String::class.java, Class.forName("com.android.internal.textservice.ISpellCheckerSessionListener"),
                Bundle::class.java, android.service.textservice.SpellCheckerService.Session::class.java, Int::class.javaPrimitiveType!!)
            val internal = ctor.newInstance("kk", null, null, session, 0)
            val set = android.service.textservice.SpellCheckerService.Session::class.java.getDeclaredMethod("setInternalISpellCheckerSession", internalCls)
            set.isAccessible = true; set.invoke(session, internal)
        } catch (_: Throwable) {}
        val m = session.javaClass.getDeclaredMethod("onCreate"); m.isAccessible = true; m.invoke(session)
        // If Robolectric did not route the locale through the internal session, set the same
        // state onCreate would have (the locale mapping itself is checked above).
        try {
            val f = session.javaClass.getDeclaredField("wanted"); f.isAccessible = true
            if (f.get(session) != LanguageLayout.KAZAKH) {
                f.set(session, LanguageLayout.KAZAKH)
                val sec = session.javaClass.getDeclaredField("expectedSecondary"); sec.isAccessible = true
                sec.set(session, setOf(LanguageLayout.CYRILLIC))
            }
        } catch (_: Throwable) {}
        IOSSpellCheckerService.loadWaitMs = 90_000
        fun check(w: String) = session.onGetSuggestions(TextInfo(w), 3)
        fun isTypo(w: String) = check(w).let { (it.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0 }
        for (w in listOf("бүгін", "жұмысқа", "барамын", "сәлем", "потом", "позвоню", "привет", "спасибо", "я", "слова"))
            assertFalse("valid word '$w' must not be underlined", isTypo(w))
        assertTrue("слем is a typo", isTypo("слем"))
        val slem = check("слем").let { s -> (0 until s.suggestionsCount).map { s.getSuggestionAt(it) } }
        assertTrue("сәлем suggested in $slem", "сәлем" in slem)
        assertTrue("превет is a typo", isTypo("превет"))
        val prevet = check("превет").let { s -> (0 until s.suggestionsCount).map { s.getSuggestionAt(it) } }
        assertTrue("привет suggested in $prevet", "привет" in prevet)
        val sentence = session.onGetSentenceSuggestionsMultiple(arrayOf(TextInfo("Бүгін жұмысқа барамын потом позвоню")), 3)[0]
        val flagged = (0 until sentence.suggestionsCount).filter {
            (sentence.getSuggestionsInfoAt(it).suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0
        }
        assertEquals("no false red underlines in mixed RU/KZ sentence", 0, flagged.size)
        DictionaryEngine.shared(svc).setLanguage(LanguageLayout.QWERTY)
    }

    @Test fun learnedWordsStayWithTheirLanguage() {
        val e = engine(LanguageLayout.KAZAKH, listOf(LanguageLayout.CYRILLIC))
        val db = UserDictionaryDb.getInstance(ctx)
        val kkWord = "қазақстандықтармын"
        val ruWord = "позвоню"
        assertFalse(e.isKnownWord(kkWord))
        e.onWordCommitted(kkWord)
        val t = System.currentTimeMillis() + 10_000
        while (db.getAllWordsForLanguage(LanguageLayout.KAZAKH.name).none { it.first == kkWord } && System.currentTimeMillis() < t) Thread.sleep(25)
        assertTrue("Kazakh word stored under KAZAKH", db.getAllWordsForLanguage(LanguageLayout.KAZAKH.name).any { it.first == kkWord })
        assertTrue("not stored under English", db.getAllWordsForLanguage(LanguageLayout.QWERTY.name).none { it.first == kkWord })
        e.setLanguage(LanguageLayout.CYRILLIC)
        val t2 = System.currentTimeMillis() + 30_000
        while (!e.isReady && System.currentTimeMillis() < t2) Thread.sleep(25)
        e.onWordCommitted(ruWord)
        val t3 = System.currentTimeMillis() + 10_000
        while (db.getAllWordsForLanguage(LanguageLayout.CYRILLIC.name).none { it.first == ruWord } && System.currentTimeMillis() < t3) Thread.sleep(25)
        assertTrue("Russian word stored under CYRILLIC", db.getAllWordsForLanguage(LanguageLayout.CYRILLIC.name).any { it.first == ruWord })
        assertTrue("Russian word not stored under KAZAKH", db.getAllWordsForLanguage(LanguageLayout.KAZAKH.name).none { it.first == ruWord })
    }
}
