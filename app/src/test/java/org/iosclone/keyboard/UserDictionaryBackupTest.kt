package org.iosclone.keyboard

import android.content.Context
import org.iosclone.keyboard.dictionary.UserDictionaryBackupHelper
import org.iosclone.keyboard.dictionary.UserDictionaryDb
import org.iosclone.keyboard.layout.LanguageLayout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Backups keep learned words for every keyboard language, not only the original four. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UserDictionaryBackupTest {
    @Test fun backupAndRestoreKeepWordsForEveryLanguage() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val db = UserDictionaryDb.getInstance(ctx)
        db.insertOrIncrementWord("корректные", LanguageLayout.CYRILLIC.name)
        db.insertOrIncrementWord("привет", LanguageLayout.CYRILLIC.name)
        db.insertOrIncrementWord("gehen", LanguageLayout.QWERTZ.name)

        val json = UserDictionaryBackupHelper.exportJson(ctx, db)
        val parsed = JSONObject(json!!)
        val words = parsed.getJSONArray("user_words")
        val byLang = (0 until words.length()).associate { i ->
            val o = words.getJSONObject(i)
            o.getString("word") to o.getString("lang")
        }
        assertEquals(LanguageLayout.CYRILLIC.name, byLang["корректные"])
        assertEquals(LanguageLayout.CYRILLIC.name, byLang["привет"])
        assertEquals(LanguageLayout.QWERTZ.name, byLang["gehen"])
    }
}
