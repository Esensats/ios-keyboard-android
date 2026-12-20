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

    private class Target(val layout: LanguageLayout, val secondary: Set<LanguageLayout>)

    private inner class IOSSession : Session() {
        private val ownEngines = HashMap<LanguageLayout, DictionaryEngine>()
        private val dictionaryAvailable = HashMap<LanguageLayout, Boolean>()
        /** Language requested by the app's session locale, or null when that locale has no layout. */
        private var wanted: LanguageLayout? = null

        override fun onClose() { ownEngines.clear() }

        override fun onCreate() {
            // The language the app asks for (its text's locale), not the keyboard's current one.
            // A missing locale falls back to English. Unknown locales and layouts without a
            // word list (Hindi, CJK, Thai…) must not fall back to English: that would
            // underline every word in red.
            val requested = try { locale } catch (_: Throwable) { null }
            wanted = if (requested.isNullOrBlank()) LanguageLayout.QWERTY
                else IOSSpellCheckerService.layoutForLocale(requested)
        }

        /** True when there is a word list for [layout]: built in, downloaded or imported. */
        private fun hasDictionary(layout: LanguageLayout): Boolean = dictionaryAvailable.getOrPut(layout) {
            val file = DictionaryEngine.wordListFor(layout)
            val path = file?.let { "dictionaries/$it" }
            val packed = path != null && Packs.isAvailable(this@IOSSpellCheckerService, path)
            val imported = ImportedDictionaries.canImport(layout) &&
                ImportedDictionaries.has(this@IOSSpellCheckerService, layout)
            packed || imported
        }

        /**
         * Which dictionary checks [word]: combine the app's requested locale, the user's
         * active keyboard and the enabled keyboards with the word's script. This lets a
         * Russian or Kazakh word be checked in Cyrillic when the app asks for en_US while
         * the user types on a Cyrillic keyboard. Returns null when no matching dictionary
         * exists (fail safe: the caller accepts the word instead of falling back to English).
         */
        private fun targetFor(word: String): Target? {
            val requested = wanted ?: return null
            // Declared subtypes without a word list (Hindi, CJK, Thai) leave text alone.
            if (DictionaryEngine.wordListFor(requested) == null && !hasDictionary(requested)) return null
            val script = scriptOf(word) ?: return null
            val prefs = try { KeyboardPreferences(this@IOSSpellCheckerService) } catch (_: Throwable) { null }
            val active = try { prefs?.activeLanguage } catch (_: Throwable) { null }
            val enabled = try { prefs?.enabledLanguages.orEmpty() } catch (_: Throwable) { emptyList() }
            val candidates = buildList {
                add(requested)
                if (active != null) add(active)
                addAll(enabled)
            }.distinct()
            val compatible = candidates.filter { layoutScript(it) == script }
            if (compatible.isEmpty() || compatible.any { !hasDictionary(it) }) return null
            val primary = compatible.first()
            val secondary = compatible.filter { it != primary }.toSet()
            return Target(primary, secondary)
        }

        /**
         * The keyboard's dictionary when it is on the same language (no second copy in
         * memory); otherwise one of our own for this language. Waits (on this background
         * thread) for it to load: answering "correct" while loading would be remembered by
         * the app, and those typos would never be underlined. Also loads the other enabled
         * dictionaries that mix with this one (Russian and Kazakh), so words of either are
         * valid in mixed sentences. Missing or failed dictionaries make the check fail safe.
         */
        private fun engineFor(target: Target): DictionaryEngine? {
            val layout = target.layout
            val shared = DictionaryEngine.shared(this@IOSSpellCheckerService)
            val e = if (shared.currentLanguage == layout) shared
                else ownEngines.getOrPut(layout) {
                    DictionaryEngine(this@IOSSpellCheckerService).also { it.setLanguage(layout) }
                }
            if (target.secondary.isNotEmpty()) e.setSecondaryLanguages(target.secondary)
            val until = System.currentTimeMillis() + loadWaitMs
            while (!e.isReady && System.currentTimeMillis() < until) Thread.sleep(25)
            if (!e.isReady) return null
            if (target.secondary.isNotEmpty()) {
                while (target.secondary.any { !e.isSecondaryLoaded(it) } && System.currentTimeMillis() < until) Thread.sleep(25)
                if (target.secondary.any { !e.isSecondaryLoaded(it) }) return null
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
            val w = word.trim()
            // Missing or unavailable dictionary, numbers, very short words, names written with
            // a capital: don't flag.
            if (w.length < 2 || w.any { it.isDigit() } || !w.all { it.isLetter() || it == '\'' })
                return accepted(cookie, seq)
            val target = targetFor(w) ?: return accepted(cookie, seq)
            val engine = engineFor(target) ?: return accepted(cookie, seq)
            if (engine.isKnownWord(w) || engine.properForm(w) != null ||
                (w[0].isUpperCase() && w.drop(1).any { it.isLowerCase() } && engine.isKnownWord(w.lowercase()))
            ) return accepted(cookie, seq)
            // Try the word in every dictionary enabled for mixed typing (Russian + Kazakh).
            val fixes = engine.getFuzzySuggestions(w, limit.coerceIn(1, 5), includeOtherLanguages = target.secondary.isNotEmpty()).toTypedArray()
            val attrs = SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO or (if (fixes.isNotEmpty()) SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS else 0)
            return SuggestionsInfo(attrs, fixes, cookie, seq)
        }

        private fun accepted(cookie: Int, seq: Int) =
            SuggestionsInfo(SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY, emptyArray(), cookie, seq)
    }

    companion object {
        /** How long a check may wait for the dictionary to load (tests on a busy machine wait longer). */
        @Volatile var loadWaitMs = 10_000L
        private val WORD = Regex("""[\p{L}']+""")

        /** The keyboard layout for a spell-checker locale, or null when we have no layout for it. */
        internal fun layoutForLocale(locale: String): LanguageLayout? =
            LanguageLayout.fromLocaleOrNull(locale)

        /**
         * Maps the locale Android asks for to a keyboard language. Non-Latin languages
         * (Russian, Kazakh, Ukrainian…) must not fall back to English: their personal
         * dictionary and word checks belong to their own locale.
         */
        fun languageForLocale(locale: String?): LanguageLayout =
            layoutForLocale(locale?.takeIf { it.isNotBlank() } ?: "en") ?: LanguageLayout.QWERTY

        /** Script a keyboard language writes in (null for layouts without word dictionaries). */
        private fun layoutScript(layout: LanguageLayout): Character.UnicodeScript? = when {
            layout.isLatin -> Character.UnicodeScript.LATIN
            layout.isCyrillic -> Character.UnicodeScript.CYRILLIC
            layout == LanguageLayout.ARABIC -> Character.UnicodeScript.ARABIC
            layout == LanguageLayout.HINDI -> Character.UnicodeScript.DEVANAGARI
            layout == LanguageLayout.THAI -> Character.UnicodeScript.THAI
            else -> null
        }

        /** The single script of the word's letters, or null for mixed scripts. */
        private fun scriptOf(word: String): Character.UnicodeScript? {
            var script: Character.UnicodeScript? = null
            for (c in word) {
                if (!c.isLetter()) continue
                val s = Character.UnicodeScript.of(c.code)
                if (script == null) script = s else if (script != s) return null
            }
            return script
        }
    }
}
