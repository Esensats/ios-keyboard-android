package org.iosclone.keyboard.ui.writingtools

import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.iosclone.keyboard.i18n.I18n
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.ui.BannerAutoplay
import org.iosclone.keyboard.settings.ui.IOSSettingsScreen
import org.iosclone.keyboard.settings.ui.IOSSettingsTheme
import org.iosclone.keyboard.settings.ui.SettingsTab
import org.iosclone.keyboard.ui.inTabs
import org.iosclone.keyboard.ui.openTab
import org.iosclone.keyboard.ui.scrollAndTap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicReference
import org.iosclone.keyboard.writingtools.FakeHttpServer

/** Compose UI for the custom AI service's optional Advanced section. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class AiAdvancedSettingsUiTest {
    @get:Rule val compose = createComposeRule()
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var prefs: KeyboardPreferences
    private val servers = ArrayList<FakeHttpServer>()

    @Before fun setUp() {
        ctx.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        I18n.load(ctx, "en")
        BannerAutoplay.enabled = false
        prefs = KeyboardPreferences(ctx).apply {
            aiProvider = "custom"
            aiPreset = "other"
            customAiBaseUrl = "http://127.0.0.1:1/v1"
            customAiModel = "deepseek-v4.1-flash"
        }
    }

    @After fun tearDown() {
        for (s in servers) s.close()
        servers.clear()
        BannerAutoplay.enabled = false
    }

    private fun show() {
        compose.setContent { IOSSettingsTheme { IOSSettingsScreen(prefs) } }
        compose.waitForIdle()
        compose.openTab(SettingsTab.TYPING)
    }

    private fun tapInDialog(label: String) {
        val nodes = compose.onAllNodesWithText(label)
        val node = nodes[nodes.fetchSemanticsNodes().size - 1]
        try { node.performScrollTo() } catch (_: Throwable) {}
        node.performClick(); compose.waitForIdle()
    }

    private fun waitForTag(tag: String, timeoutMs: Long = 5000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(25)
        }
        assertTrue("$tag did not appear", compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty())
    }

    private fun respondServer(code: Int, body: String, headers: Map<String, String> = emptyMap(), capture: AtomicReference<String?>? = null): FakeHttpServer {
        val server = FakeHttpServer { req ->
            capture?.set(req.body)
            FakeHttpServer.Response(code, body, headers)
        }
        servers += server
        return server
    }

    @Test fun advancedSectionHiddenForGemini() {
        prefs.aiProvider = "gemini"
        show()
        assertTrue(compose.onAllNodesWithText("Advanced").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Test Connection").fetchSemanticsNodes().isEmpty())
    }

    @Test fun advancedSectionEditsOptions() {
        show()
        compose.inTabs("Advanced").performScrollTo()
        assertTrue(compose.onAllNodesWithText("Test Connection").fetchSemanticsNodes().isNotEmpty())

        // Temperature.
        compose.inTabs("Temperature").scrollAndTap(); compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("0.7")
        compose.waitForIdle()
        tapInDialog("Save")
        assertEquals("0.7", prefs.customAiTemperature)
        compose.inTabs("0.7").assertExists()

        // Max output tokens.
        compose.inTabs("Maximum Output Tokens").scrollAndTap(); compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("256")
        compose.waitForIdle()
        tapInDialog("Save")
        assertEquals("256", prefs.customAiMaxTokens)
        compose.inTabs("256").assertExists()

        // Reasoning effort.
        compose.inTabs("Reasoning Effort").scrollAndTap(); compose.waitForIdle()
        tapInDialog("High")
        assertEquals("high", prefs.customAiReasoningEffort)

        // Provider JSON fields.
        compose.inTabs("Provider JSON Fields").scrollAndTap(); compose.waitForIdle()
        compose.onNodeWithTag("ai_extra_json_field").performTextReplacement("""{"seed":7}""")
        compose.waitForIdle()
        tapInDialog("Save")
        assertEquals("""{"seed":7}""", prefs.customAiExtraJson)
        compose.inTabs("Configured").assertExists()

        // Timeouts.
        compose.inTabs("Connect Timeout").scrollAndTap(); compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("30")
        compose.waitForIdle()
        tapInDialog("Save")
        assertEquals(30, prefs.customAiConnectTimeoutSec)
        compose.inTabs("Read Timeout").scrollAndTap(); compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("120")
        compose.waitForIdle()
        tapInDialog("Save")
        assertEquals(120, prefs.customAiReadTimeoutSec)
    }

    @Test fun customHeadersAreAddedMaskedAndDeleted() {
        show()
        compose.inTabs("Custom Headers").scrollAndTap(); compose.waitForIdle()
        compose.onNodeWithTag("ai_headers_sheet").assertExists()
        compose.onNodeWithTag("header_name_field").performTextReplacement("X-Session-Id")
        compose.onNodeWithTag("header_value_field").performTextReplacement("sess-secret-123")
        compose.waitForIdle()
        tapInDialog("Save")
        // The list shows the name and masked bullets, not the secret value.
        assertTrue(compose.onAllNodesWithText("X-Session-Id").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("••••••••").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("sess-secret-123", substring = true).fetchSemanticsNodes().isEmpty())
        tapInDialog("Done")
        assertEquals(1, prefs.customAiHeaders.size)
        assertEquals("X-Session-Id", prefs.customAiHeaders[0].name)
        assertEquals("sess-secret-123", prefs.customAiHeaders[0].value)

        // Reopen, the saved value is still masked, then delete it.
        compose.inTabs("Custom Headers").scrollAndTap(); compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("sess-secret-123", substring = true).fetchSemanticsNodes().isEmpty())
        tapInDialog("Delete")
        tapInDialog("Done")
        assertTrue(prefs.customAiHeaders.isEmpty())
    }

    @Test fun testConnectionWorksWithSyntheticRequest() {
        val body = AtomicReference<String?>(null)
        val server = respondServer(200, """{"choices":[{"message":{"role":"assistant","content":"OK"}}]}""", capture = body)
        prefs.customAiBaseUrl = "http://127.0.0.1:${server.port}/v1"
        prefs.customAiKey = "sk-test-key"
        show()
        compose.inTabs("Test Connection").scrollAndTap()
        waitForTag("ai_test_result")
        assertTrue(compose.onAllNodesWithText("Connection Works").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("response parsing", substring = true).fetchSemanticsNodes().isNotEmpty())
        tapInDialog("Done")
        val sent = body.get()!!
        assertTrue(sent.contains("Reply with the single word: OK"))
        assertFalse(sent.contains("my private text"))
    }

    @Test fun testConnectionFailureShowsExpandableCopyableDetails() {
        val secret = "sk-very-secret-key-999"
        val headerSecret = "session-secret-888"
        prefs.customAiHeaders = listOf(org.iosclone.keyboard.writingtools.AiHeader("X-Session-Id", headerSecret))
        prefs.customAiKey = secret
        val server = respondServer(
            401,
            """{"error":{"message":"Bad key $secret and $headerSecret","type":"invalid_request_error"}}""",
            mapOf("x-request-id" to "req_ui_123")
        )
        prefs.customAiBaseUrl = "http://127.0.0.1:${server.port}/v1"
        show()
        compose.inTabs("Test Connection").scrollAndTap()
        waitForTag("ai_test_result")
        assertTrue(compose.onAllNodesWithText("Connection Failed").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Show Details").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("ai_test_details").assertExists()
        val shown = compose.onAllNodesWithText("HTTP status: 401", substring = true).fetchSemanticsNodes()
        assertTrue(shown.isNotEmpty())
        val details = compose.onAllNodesWithText("Request ID: req_ui_123", substring = true).fetchSemanticsNodes()
        assertTrue(details.isNotEmpty())
        assertTrue(compose.onAllNodesWithText(secret, substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText(headerSecret, substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Copy Details").performClick(); compose.waitForIdle()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        assertTrue(copied.contains("HTTP status: 401"))
        assertTrue(copied.contains("Request ID: req_ui_123"))
        assertFalse(copied.contains(secret) || copied.contains(headerSecret))
    }

    @Test fun testConnectionNeedsAddressAndModel() {
        prefs.customAiBaseUrl = ""
        prefs.customAiModel = ""
        show()
        compose.inTabs("Test Connection").scrollAndTap(); compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Set the server address and model first.").fetchSemanticsNodes().isNotEmpty())
    }
}
