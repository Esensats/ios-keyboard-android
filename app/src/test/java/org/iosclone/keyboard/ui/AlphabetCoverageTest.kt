package org.iosclone.keyboard.ui

import org.iosclone.keyboard.layout.KeyboardLayoutFactory
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every letter of a language's common words must be on a key or in a key's accent bar. */
class AlphabetCoverageTest {
    private val files = mapOf(
        LanguageLayout.QWERTY to "en", LanguageLayout.SPANISH to "es", LanguageLayout.AZERTY to "fr", LanguageLayout.QWERTZ to "de",
        LanguageLayout.CYRILLIC to "ru", LanguageLayout.ITALIAN to "it", LanguageLayout.PORTUGUESE to "pt", LanguageLayout.DUTCH to "nl",
        LanguageLayout.POLISH to "pl", LanguageLayout.SWEDISH to "sv", LanguageLayout.NORWEGIAN to "no", LanguageLayout.DANISH to "da",
        LanguageLayout.TURKISH to "tr", LanguageLayout.INDONESIAN to "id", LanguageLayout.UKRAINIAN to "uk",
        LanguageLayout.KAZAKH to "kk"
    )

    /** Arabic, Hindi, Thai, Korean have no word list: check their full alphabets. */
    private val alphabets = mapOf(
        LanguageLayout.ARABIC to "ابتثجحخدذرزسشصضطظعغفقكلمنهويءآأإؤئةى",
        LanguageLayout.THAI to "กขฃคฅฆงจฉชซฌญฎฏฐฑฒณดตถทธนบปผฝพฟภมยรลวศษสหฬอฮะัาำิีึืุูเแโใไ่้๊๋็์",
        LanguageLayout.KOREAN to "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎㅏㅐㅑㅒㅓㅔㅕㅖㅗㅛㅜㅠㅡㅣ",
        LanguageLayout.HINDI to "अआइईउऊऋएऐओऔकखगघङचछजझञटठडढणतथदधनपफबभमयरलवशषसहािीुूृेैोौंःँ्",
        LanguageLayout.CYRILLIC to "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
        LanguageLayout.UKRAINIAN to "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя",
        LanguageLayout.KAZAKH to "абвгдеёжзийклмнопрстуфхцчшщъыьэюяәіңғүұқөһ"
    )

    private fun typeable(lang: LanguageLayout): Set<String> {
        val out = HashSet<String>()
        for (mode in listOf(KeyboardMode.LOWERCASE, KeyboardMode.UPPERCASE)) {
            for (k in KeyboardLayoutFactory.createLayout(lang, mode).rows.flatten()) {
                out += k.label; out += k.label.lowercase(); out += k.accents; out += k.accents.map { it.lowercase() }
            }
        }
        return out
    }

    @Test fun everyLetterCanBeTyped() {
        val missing = ArrayList<String>()
        for ((lang, code) in files) {
            // Words of this language's script only (subtitle lists contain some English, and Russian in Ukrainian).
            val cyr = lang == LanguageLayout.CYRILLIC || lang == LanguageLayout.UKRAINIAN || lang == LanguageLayout.KAZAKH
            val chars = (File(System.getProperty("packs.dir"), "dictionaries/${code}_words.txt").takeIf { it.isFile } ?: File("src/main/assets/dictionaries/${code}_words.txt")).readLines().take(3000)
                .map { it.substringBefore('\t') }
                .filter { w -> if (cyr) w.all { it in '\u0400'..'\u04FF' } else w.none { it in '\u0400'..'\u04FF' } }
                .filter { w -> lang != LanguageLayout.UKRAINIAN || w.none { it in "ъыэё" } }
                .filter { w -> lang != LanguageLayout.CYRILLIC || w.all { it in "абвгдеёжзийклмнопрстуфхцчшщъыьэюя-" } }
                .flatMap { it.filter { c -> c.isLetter() }.map { c -> c.toString() } }.toSet()
            val ok = typeable(lang)
            val miss = chars.filter { it !in ok && it.lowercase() !in ok }
            if (miss.isNotEmpty()) missing += "$lang: ${miss.sorted().joinToString("")}"
        }
        for ((lang, abc) in alphabets) {
            val ok = typeable(lang)
            val miss = abc.map { it.toString() }.filter { it !in ok }
            if (miss.isNotEmpty()) missing += "$lang: ${miss.joinToString("")}"
        }
        assertTrue(missing.joinToString("\n"), missing.isEmpty())
    }
}
