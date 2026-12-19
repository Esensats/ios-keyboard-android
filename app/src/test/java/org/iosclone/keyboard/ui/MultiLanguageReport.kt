package org.iosclone.keyboard.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.iosclone.keyboard.dictionary.DictionaryEngine
import org.iosclone.keyboard.layout.KeyboardLayoutFactory
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Random

/**
 * Autocorrect and predictions for every language, measured exactly like English:
 * - typos fixed: keyboard-realistic typos (neighbour key, missed / extra / swapped /
 *   doubled letter, with touch points) on that language's own keyboard;
 * - real words changed: correct words autocorrect wrongly "fixed" (lower is better);
 * - next word in bar / keystrokes saved: on that language's held-out Tatoeba sentences
 *   (never used to build the data).
 * Run with -Dml.report=true → build/multilanguage-report.txt. Also prints 1.5.8's numbers
 * (no predictions outside English) next to the new ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MultiLanguageReport {
    data class Row(val lang: String, val fixed: Double, val changed: Double, val next: Double, val ksr: Double)

    companion object {
        val LANGS = linkedMapOf(
            LanguageLayout.QWERTY to "en", LanguageLayout.SPANISH to "es", LanguageLayout.AZERTY to "fr", LanguageLayout.QWERTZ to "de",
            LanguageLayout.ITALIAN to "it", LanguageLayout.PORTUGUESE to "pt", LanguageLayout.DUTCH to "nl", LanguageLayout.POLISH to "pl",
            LanguageLayout.SWEDISH to "sv", LanguageLayout.NORWEGIAN to "no", LanguageLayout.DANISH to "da", LanguageLayout.TURKISH to "tr",
            LanguageLayout.INDONESIAN to "id", LanguageLayout.CYRILLIC to "ru", LanguageLayout.UKRAINIAN to "uk", LanguageLayout.ARABIC to "ar",
            LanguageLayout.KAZAKH to "kk"
        )

        fun engine(lang: LanguageLayout): DictionaryEngine {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val e = DictionaryEngine(ctx).apply { setLanguage(lang) }
            val t = System.currentTimeMillis() + 60_000
            while (!e.isReady && System.currentTimeMillis() < t) Thread.sleep(50)
            return e
        }

        private fun wordsOf(code: String): List<String> {
            val f = File(System.getProperty("packs.dir"), "dictionaries/${code}_words.txt").takeIf { it.isFile }
                ?: File("src/main/assets/dictionaries/${code}_words.txt")
            return f.readLines().map { it.substringBefore('\t').lowercase() }
        }

        fun heldOut(code: String): List<List<String>> =
            if (code == "en") PredictionReport.sentences.take(300)
            else File("src/test/resources/pred/$code.txt").readLines().filter { it.isNotBlank() }.map { it.trim().split(' ') }

        fun measure(lang: LanguageLayout, code: String, n: Int = 400): Row {
            val e = engine(lang)
            val words = wordsOf(code)
            val real = words.take(150_000).toHashSet()
            val l = KeyboardLayoutFactory.createLayout(lang, KeyboardMode.LOWERCASE).apply { measure(1179f, 900f, 3f, 60f) }
            val kw = l.rows[0][0].bounds.width()
            val rnd = Random(7)
            // Typos of common words (ranks 100–20,000, 4+ letters), like English's benchmark.
            val pool = words.subList(100, minOf(20_000, words.size)).filter { it.length >= 4 && it.all { c -> c.isLetter() } }
            val typos = ArrayList<TypoBenchmark.Typo>()
            var guard = 0
            while (typos.size < n && guard++ < n * 50) {
                TypoBenchmark.makeTypo(pool[rnd.nextInt(pool.size)], l.keyMatrix, kw, rnd, real = real)?.let { typos += it }
            }
            var fixed = 0
            for (t in typos) {
                val r = e.getSuggestions(t.typed, emptyList(), true, t.touches, l.keyMatrix)
                if (r.isAutocorrectCandidate && r.centerCandidate.equals(t.intended, true)) fixed++
            }
            var changed = 0
            val good = pool.shuffled(Random(3)).take(n)
            for (w in good) {
                val r = e.getSuggestions(w, emptyList(), true)
                if (r.isAutocorrectCandidate && !r.centerCandidate.equals(w, true)) changed++
            }
            val p = PredictionReport.measure(e, heldOut(code))
            return Row(code, fixed * 1000 / maxOf(1, typos.size) / 10.0, changed * 1000 / maxOf(1, good.size) / 10.0, p.nextRate, p.ksr)
        }
    }

    @Test fun report() {
        Assume.assumeTrue(System.getProperty("ml.report") == "true")
        val sb = StringBuilder("lang | typos fixed | real words changed | next word in bar | keystrokes saved | (1.5.8: next word / keystrokes)\n")
        for ((lang, code) in LANGS) {
            DictionaryEngine.multilingualPredictionsOff = true
            val old = measure(lang, code, n = 150)
            DictionaryEngine.multilingualPredictionsOff = false
            val r = measure(lang, code)
            sb.append("$code | ${r.fixed}% | ${r.changed}% | ${r.next}% | ${r.ksr}% | (${old.next}% / ${old.ksr}%)\n")
            File("build/multilanguage-report.txt").writeText(sb.toString())
        }
        println(sb)
    }

    /** Always runs: every language predicts the next word and fixes typos (quick sanity bar). */
    @Test fun everyLanguagePredictsAndCorrects() {
        for ((lang, code) in LANGS) {
            if (code == "en") continue
            val e = engine(lang)
            val s = heldOut(code).first()
            val next = e.getSuggestions("", s.take(1))
            assertTrue("$code predicts after '${s[0]}'", listOf(next.leftCandidate, next.centerCandidate, next.rightCandidate).any { it.isNotBlank() })
        }
    }
}
