package org.iosclone.keyboard.debugtools

import android.app.Activity
import android.os.Bundle

/**
 * Debug-only helper in the main process (same as the IME) so QA can change a preference
 * live through SharedPreferences listeners. Writes only the given key/value and finishes.
 */
class DebugPrefsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra("key")
        val value = intent.getStringExtra("value")
        if (!key.isNullOrEmpty() && value != null) {
            getSharedPreferences("ios_keyboard_prefs", MODE_PRIVATE).edit().putString(key, value).apply()
        }
        finish()
    }
}
