package org.iosclone.keyboard.spell

import android.service.textservice.SpellCheckerService
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import org.iosclone.keyboard.dictionary.DictionaryEngine
import org.iosclone.keyboard.dictionary.ImportedDictionaries
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.Packs

/**
 * System spell checker (Settings › Spell checker): apps underline misspelled words in
 * red and offer the keyboard's own fixes, like iOS. Uses the same dictionary as the
 * keyboard (shared in memory, never a second copy).
 */
class IOSSpellCheckerService : SpellCheckerService() {
    override fun createSession(): Session = IOSSession()

    private inner class IOSSession : Session() {
        private var own: DictionaryEngine? = null
        private var wanted = LanguageLayout.QWERTY
        private var expectedSecondary: Set<LanguageLayout> = emptySet()

        override fun onClose() { own = null }

        override fun onCreate() {
            // The language the app asks for (its text's locale), not the keyboard's current one.
            wanted = try {
                languageForLocale(locale)
            } catch (_: Throwable) { LanguageLayout.QWERTY }
            expectedSecondary = try {
                val enabled = KeyboardPreferences(this@IOSSpellCheckerService).enabledLanguages
                enabled.filter { it != wanted && DictionaryEngine.wordListFor(it) != null &&
                    // Same-script keyboards mix; English also accepts enabled Cyrillic keyboards so
                    // apps that ask for en_US while the user types Russian/Kazakh don't underline them.
                    ((wanted.isLatin && it.isLatin) || (wanted.isCyrillic && it.isCyrillic) ||
                        (wanted == LanguageLayout.QWERTY && it.isCyrillic)) &&
                    DictionaryEngine.packsFor(it).all { p -> Packs.isAvailable(this@IOSSpellCheckerService, p) }
                }.toSet()
            } catch (_: Exception) { emptySet() }
        }

        /**
         * The keyboard's dictionary when it is on the same language (no second copy in
         * memory); otherwise one of our own for this language. Waits (on this background
         * thread) for it to load: answering "correct" while loading would be remembered by
         * the app, and those typos would never be underlined. Also loads the other enabled
         * dictionaries that mix with this one (Russian and Kazakh), so words of either are
         * valid in mixed sentences.
         */
        private val engine: DictionaryEngine get() {
            val shared = DictionaryEngine.shared(this@IOSSpellCheckerService)
            val e = if (shared.currentLanguage == wanted) shared
                else own ?: DictionaryEngine(this@IOSSpellCheckerService).also { it.setLanguage(wanted); own = it }
            if (expectedSecondary.isNotEmpty()) e.setSecondaryLanguages(expectedSecondary)
            val loadable = DictionaryEngine.wordListFor(wanted) != null || ImportedDictionaries.has(this@IOSSpellCheckerService, wanted)
            val until = System.currentTimeMillis() + loadWaitMs
            if (loadable) {
                while (!e.isReady && System.currentTimeMillis() < until) Thread.sleep(25)
                if (e.isReady && expectedSecondary.isNotEmpty()) {
                    while (expectedSecondary.any { !e.isSecondaryLoaded(it) } && System.currentTimeMillis() < until) Thread.sleep(25)
                }
            }
            return e
        }

        override fun onGetSuggestions(textInfo: TextInfo?, suggestionsLimit: Int): SuggestionsInfo =
            check(textInfo?.text.orEmpty(), suggestionsLimit, textInfo?.cookie ?: 0, textInfo?.sequence ?: 0)

        override fun onGetSentenceSuggestionsMultiple(textInfos: Array<out TextInfo>?, suggestionsLimit: Int): Array<SentenceSuggestionsInfo> =
            (textInfos ?: emptyArray()).map { ti ->
                val text = ti.text.orEmpty()
                val infos = ArrayList<SuggestionsInfo>(); val offsets = ArrayList<Int>(); val lengths = ArrayList<Int>()
                for (m in WORD.findAll(text)) {
                    infos += check(m.value, suggestionsLimit, ti.cookie, ti.sequence); offsets += m.range.first; lengths += m.value.length
                }
                SentenceSuggestionsInfo(infos.toTypedArray(), offsets.toIntArray(), lengths.toIntArray())
            }.toTypedArray()

        fun check(word: String, limit: Int, cookie: Int, seq: Int): SuggestionsInfo {
            val engine = engine
            val w = word.trim()
            // Not loaded yet, numbers, very short words, names written with a capital: don't flag.
            if (!engine.isReady || w.length < 2 || w.any { it.isDigit() } || !w.all { it.isLetter() || it == '\'' } ||
                engine.isKnownWord(w) || engine.properForm(w) != null || (w[0].isUpperCase() && w.drop(1).any { it.isLowerCase() } && engine.isKnownWord(w.lowercase()))
            ) return SuggestionsInfo(SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY, emptyArray(), cookie, seq)
            // Try the word in every dictionary enabled for mixed typing (Russian + Kazakh).
            val fixes = engine.getFuzzySuggestions(w, limit.coerceIn(1, 5), includeOtherLanguages = true).toTypedArray()
            val attrs = SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO or (if (fixes.isNotEmpty()) SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS else 0)
            return SuggestionsInfo(attrs, fixes, cookie, seq)
        }
    }

    companion object {
        /** How long a check may wait for the dictionary to load (tests on a busy machine wait longer). */
        @Volatile var loadWaitMs = 10_000L
        private val WORD = Regex("""[\p{L}']+""")

        /**
         * Maps the locale Android asks for to a keyboard language. Non-Latin languages
         * (Russian, Kazakh, Ukrainian…) must not fall back to English: their personal
         * dictionary and word checks belong to their own locale.
         */
        fun languageForLocale(locale: String?): LanguageLayout =
            LanguageLayout.fromLocale(locale?.takeIf { it.isNotBlank() } ?: "en")
    }
}
