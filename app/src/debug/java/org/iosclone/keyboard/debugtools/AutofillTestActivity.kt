package org.iosclone.keyboard.debugtools

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Debug-only editor form in a separate process (:editor), so the keyboard talks to it
 * over a remote InputConnection. Explicit buttons choose the synthetic provider mode and
 * request autofill for the focused field. Never writes the clipboard or logs secrets.
 */
class AutofillTestActivity : Activity() {
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var otp: EditText
    private lateinit var status: TextView
    private lateinit var autofillManager: AutofillManager
    private var mode = SyntheticAutofillMode.INLINE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        autofillManager = getSystemService(AutofillManager::class.java)
        mode = intent.getStringExtra("mode") ?: SyntheticAutofillMode.read(this)
        SyntheticAutofillMode.write(this, mode)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        status = TextView(this).apply { text = "Mode: $mode"; textSize = 15f }
        root.addView(status)

        username = EditText(this).apply {
            hint = "Username"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            setImeOptions(EditorInfo.IME_ACTION_NEXT)
        }
        password = EditText(this).apply {
            hint = "Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            setImeOptions(EditorInfo.IME_ACTION_NEXT)
        }
        otp = EditText(this).apply {
            hint = "One-time code"
            inputType = InputType.TYPE_CLASS_NUMBER
            setAutofillHints("smsOTPCode")
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            setImeOptions(EditorInfo.IME_ACTION_DONE)
        }
        root.addView(username)
        root.addView(password)
        root.addView(otp)

        fun addButton(label: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                setOnClickListener { action() }
            })
        }
        fun selectMode(m: String) {
            mode = m
            SyntheticAutofillMode.write(this, m)
            status.text = "Mode: $m"
        }
        addButton("Inline suggestions") { selectMode(SyntheticAutofillMode.INLINE) }
        addButton("Pinned action") { selectMode(SyntheticAutofillMode.PINNED) }
        addButton("Single action") { selectMode(SyntheticAutofillMode.SINGLE) }
        addButton("Locked (real auth)") { selectMode(SyntheticAutofillMode.AUTH) }
        addButton("Classic menu only") { selectMode(SyntheticAutofillMode.CLASSIC) }
        addButton("Request autofill") { requestForFocused() }
        addButton("Clear form") { username.setText(""); password.setText(""); otp.setText("") }
        fun copyClip(text: String, marked: Boolean) {
            val clip = android.content.ClipData.newPlainText("test", text)
            if (marked) clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
            (getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        }
        fun setPref(key: String, value: String) {
            // Preferences live in the main process with the IME; this activity is remote (:editor).
            startActivity(Intent(this, DebugPrefsActivity::class.java).putExtra("key", key).putExtra("value", value))
        }
        addButton("Copy ordinary") { copyClip("Meet at 7 near the station", false) }
        addButton("Copy code") { copyClip("482913", false) }
        addButton("Copy marked private") { copyClip("marked-private-token", true) }
        addButton("Theme: Light") { setPref("theme_mode", "LIGHT") }
        addButton("Theme: Dark") { setPref("theme_mode", "DARK") }
        addButton("Language: English LTR") {
            setPref("app_language", "system"); setPref("active_language", "QWERTY")
            status.text = "Mode: $mode (English)"
        }
        addButton("Language: Arabic RTL") {
            setPref("app_language", "ar"); setPref("active_language", "ARABIC")
            status.text = "Mode: $mode (العربية)"
        }

        setContentView(ScrollView(this).apply { addView(root) })
        root.post {
            if (intent.getBooleanExtra("copy_ordinary", false)) copyClip("Meet at 7 near the station", false)
            if (intent.getBooleanExtra("copy_code", false)) copyClip("482913", false)
            if (intent.getBooleanExtra("copy_marked", false)) copyClip("marked-private-token", true)
            when (intent.getStringExtra("theme")?.lowercase()) {
                "light" -> setPref("theme_mode", "LIGHT")
                "dark" -> setPref("theme_mode", "DARK")
            }
            when (intent.getStringExtra("language")?.lowercase()) {
                "ar", "arabic" -> { setPref("app_language", "ar"); setPref("active_language", "ARABIC") }
                "en", "english" -> { setPref("app_language", "system"); setPref("active_language", "QWERTY") }
            }
        }

        val focus = intent.getStringExtra("focus") ?: "username"
        val target = when (focus) {
            "password" -> password
            "otp" -> otp
            else -> username
        }
        target.requestFocus()
        if (intent.getBooleanExtra("request", false)) {
            target.postDelayed({ requestAutofill(target) }, 500)
        }
    }

    private fun requestForFocused() {
        val focused = currentFocus ?: username
        requestAutofill(focused)
    }

    private fun requestAutofill(view: View) {
        try {
            if (autofillManager.isEnabled) autofillManager.requestAutofill(view)
            else autofillManager.requestAutofill(view)
        } catch (_: Exception) {}
    }
}
