package org.iosclone.keyboard.ui.writingtools

import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.theme.ThemeColors
import org.iosclone.keyboard.writingtools.AiHeader
import org.iosclone.keyboard.writingtools.FakeHttpServer
import org.iosclone.keyboard.writingtools.GeminiWritingToolsClient
import org.iosclone.keyboard.writingtools.WritingToolsPanelView
import org.iosclone.keyboard.writingtools.WritingToolsTask
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** Writing Tools errors keep the friendly message and offer expandable, copyable details. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class WritingToolsErrorDetailsTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private var server: FakeHttpServer? = null

    @After fun clean() {
        server?.close()
        ctx.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowLog.clear()
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun findClickableText(v: View, label: String): View? {
        if (v is TextView && v.isClickable && v.text.toString() == label) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findClickableText(v.getChildAt(i), label)?.let { return it }
        return null
    }

    @Test fun errorDetailsExpandCopyAndNeverIncludeSecrets() = runBlocking {
        val secret = "sk-panel-secret-123456"
        val headerSecret = "session-panel-secret-789"
        val userText = "private sentence from the user"
        val body = """{"error":{"message":"Bad key $secret session $headerSecret input $userText","type":"invalid_request_error"}}"""
        val s = FakeHttpServer { FakeHttpServer.Response(401, body, mapOf("x-request-id" to "req_panel_1")) }.also { server = it }
        ShadowLog.clear()
        val prefs = KeyboardPreferences(ctx).apply {
            aiProvider = "custom"
            aiPreset = "other"
            customAiBaseUrl = "http://127.0.0.1:${s.port}/v1"
            customAiModel = "model-x"
            customAiKey = secret
            customAiHeaders = listOf(AiHeader("X-Session-Id", headerSecret))
        }
        val options = prefs.customAiRequestOptions()
        val failure = GeminiWritingToolsClient(ctx).apply { skipNetworkCheck = true }
            .executeCustom(prefs.customAiBaseUrl, secret, "model-x", WritingToolsTask.PROOFREAD, userText, options = options)
            .exceptionOrNull()!!
        val panel = WritingToolsPanelView(ctx).apply {
            applyTheme(ThemeColors.Light)
            open(userText)
            showErrorForTest(WritingToolsPanelView.Tool.PROOFREAD, failure)
        }
        val before = panel.textsForTest()
        assertTrue(before.any { it.contains("AI key was rejected") })
        assertTrue(before.contains("Show Details"))
        assertFalse(before.any { it.contains(secret) || it.contains(headerSecret) || it.contains(userText) })
        assertFalse(before.any { it.contains("req_panel_1") })

        findClickableText(panel, "Show Details")!!.performClick()
        val expanded = panel.textsForTest()
        assertTrue(expanded.any { it.contains("HTTP status: 401") })
        assertTrue(expanded.any { it.contains("Request ID: req_panel_1") })
        assertTrue(expanded.any { it.contains("Error type: invalid_request_error") })
        assertTrue(expanded.any { it.contains("[redacted]") })
        assertTrue(expanded.contains("Copy Details"))
        assertTrue(expanded.contains("Hide Details"))
        assertFalse(expanded.any { it.contains(secret) || it.contains(headerSecret) || it.contains(userText) })

        findClickableText(panel, "Copy Details")!!.performClick()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = cm.primaryClip!!.getItemAt(0).text.toString()
        assertTrue(copied.contains("HTTP status: 401"))
        assertTrue(copied.contains("Request ID: req_panel_1"))
        assertFalse(copied.contains(secret) || copied.contains(headerSecret) || copied.contains(userText))

        val logs = ShadowLog.getLogs().joinToString("\n") { it.msg + " " + (it.throwable?.message ?: "") }
        assertFalse(logs.contains(secret) || logs.contains(headerSecret) || logs.contains(userText))

        // Collapses again.
        findClickableText(panel, "Hide Details")!!.performClick()
        assertTrue(panel.textsForTest().contains("Show Details"))
    }
}
