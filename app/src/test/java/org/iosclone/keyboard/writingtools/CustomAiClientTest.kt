package org.iosclone.keyboard.writingtools

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.iosclone.keyboard.settings.FullBackup
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.ShareSetup
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.atomic.AtomicInteger

/** Custom OpenAI-compatible client: request building, headers, diagnostics, redirects, Test Connection. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomAiClientTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val servers = ArrayList<FakeHttpServer>()

    @Before fun clean() {
        ctx.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowLog.clear()
    }

    @After fun stopServers() {
        for (s in servers) s.close()
        servers.clear()
    }

    private fun start(handler: (FakeHttpServer.Request) -> FakeHttpServer.Response): FakeHttpServer {
        val server = FakeHttpServer(handler)
        servers += server
        return server
    }

    private fun base(s: FakeHttpServer) = s.baseUrl

    private fun respond(code: Int, body: String, headers: Map<String, String> = emptyMap()) =
        FakeHttpServer.Response(code, body, headers)

    private fun ok(content: String, headers: Map<String, String> = emptyMap()) = """{"choices":[{"message":{"role":"assistant","content":${JSONObject.quote(content)}}}]}"""

    private fun client() = GeminiWritingToolsClient(ctx).apply { skipNetworkCheck = true }

    @Test fun defaultsKeepTemperatureAndParseResponse() = runBlocking {
        var seen: FakeHttpServer.Request? = null
        val s = start { req -> seen = req; respond(200, ok("Fixed text.")) }
        val r = client().executeCustom("${base(s)}/v1", "sk-secret", "model-x", WritingToolsTask.PROOFREAD, "some text")
        assertEquals("Fixed text.", r.getOrThrow())
        val body = JSONObject(seen!!.body)
        assertEquals(0.3, body.getDouble("temperature"), 0.0001)
        assertEquals("model-x", body.getString("model"))
        assertFalse(body.has("max_tokens"))
        assertFalse(body.has("reasoning_effort"))
        assertEquals("Bearer sk-secret", seen!!.headers["authorization"])
        assertTrue(seen!!.path.endsWith("/v1/chat/completions"))
        assertTrue(seen!!.body.contains("some text"))
    }

    @Test fun customOptionsSendHeadersParametersAndExtraFields() = runBlocking {
        var seen: FakeHttpServer.Request? = null
        val s = start { req -> seen = req; respond(200, ok("Changed.")) }
        val options = AiRequestOptions(
            headers = listOf(AiHeader("X-Session-Id", "session-secret-abc"), AiHeader("X-Custom", "hello")),
            temperature = 0.7,
            maxOutputTokens = 128,
            reasoningEffort = "high",
            extraJson = JSONObject("""{"seed":7,"top_p":0.9,"model":"ignored","messages":"ignored"}"""),
        )
        val r = client().executeCustom("${base(s)}/v1", "sk-key", "model-x", WritingToolsTask.REWRITE, "hello", options = options)
        assertEquals("Changed.", r.getOrThrow())
        val body = JSONObject(seen!!.body)
        assertEquals("model-x", body.getString("model"))
        assertTrue(body.getJSONArray("messages").length() == 1)
        assertEquals(0.7, body.getDouble("temperature"), 0.0001)
        assertEquals(128, body.getInt("max_tokens"))
        assertEquals("high", body.getString("reasoning_effort"))
        assertEquals(7, body.getInt("seed"))
        assertEquals(0.9, body.getDouble("top_p"), 0.0001)
        assertEquals("session-secret-abc", seen!!.headers["x-session-id"])
        assertEquals("hello", seen!!.headers["x-custom"])
        assertEquals("Bearer sk-key", seen!!.headers["authorization"])
    }

    @Test fun unsetOptionalParametersAreOmitted() = runBlocking {
        var seen: FakeHttpServer.Request? = null
        val s = start { req -> seen = req; respond(200, ok("ok")) }
        val options = AiRequestOptions(temperature = null, maxOutputTokens = null, reasoningEffort = null, extraJson = null)
        client().executeCustom("${base(s)}/v1", "", "m", WritingToolsTask.PROOFREAD, "hi", options = options).getOrThrow()
        val body = JSONObject(seen!!.body)
        assertFalse(body.has("temperature"))
        assertFalse(body.has("max_tokens"))
        assertFalse(body.has("reasoning_effort"))
        assertEquals("m", body.getString("model"))
        assertFalse(seen!!.headers.containsKey("authorization"))
    }

    @Test fun preferencesRoundTripAdvancedSettings() {
        val prefs = KeyboardPreferences(ctx)
        assertEquals("0.3", prefs.customAiTemperature)
        assertEquals(12, prefs.customAiConnectTimeoutSec)
        assertEquals(60, prefs.customAiReadTimeoutSec)
        assertTrue(prefs.customAiHeaders.isEmpty())

        prefs.customAiHeaders = listOf(AiHeader("X-Session-Id", "session-secret"), AiHeader("X-Extra", "v"))
        prefs.customAiTemperature = ""
        prefs.customAiMaxTokens = "256"
        prefs.customAiReasoningEffort = "medium"
        prefs.customAiExtraJson = """{"seed":7}"""
        prefs.customAiConnectTimeoutSec = 30
        prefs.customAiReadTimeoutSec = 120
        val opts = prefs.customAiRequestOptions()
        assertNull(opts.temperature)
        assertEquals(256, opts.maxOutputTokens)
        assertEquals("medium", opts.reasoningEffort)
        assertEquals(7, opts.extraJson!!.getInt("seed"))
        assertEquals(30_000, opts.connectTimeoutMs)
        assertEquals(120_000, opts.readTimeoutMs)
        assertEquals(listOf("X-Session-Id" to "session-secret", "X-Extra" to "v"), opts.headers.map { it.name to it.value })
    }

    @Test fun unsafeHeaderNamesAndMultilineValuesAreDropped() {
        val prefs = KeyboardPreferences(ctx)
        prefs.customAiHeaders = listOf(
            AiHeader("Host", "evil.example"),
            AiHeader("X-Session-Id", "ok-secret"),
            AiHeader("Bad Name", "v"),
            AiHeader("X-Line", "a\nb"),
        )
        assertEquals(listOf("X-Session-Id" to "ok-secret"), prefs.customAiHeaders.map { it.name to it.value })
        // Direct options with invalid entries are skipped by the request header builder too.
        assertFalse(AiHeader.isAllowedName("Content-Length"))
        assertFalse(AiHeader.isAllowedName("X Bad"))
        assertTrue(AiHeader.isAllowedName("X-Session-Id"))
    }

    @Test fun providerErrorsBecomeFriendlyMessagesWithSanitizedDiagnostics() = runBlocking {
        val apiKey = "sk-super-secret-key-123456"
        val headerSecret = "session-very-secret-999"
        val userText = "my private selected sentence"
        val longTail = "x".repeat(500)
        val providerBody = JSONObject()
            .put("error", JSONObject()
                .put("message", "Incorrect API key $apiKey; session $headerSecret; input $userText; Bearer leaked-token-123; $longTail")
                .put("type", "invalid_request_error")
                .put("code", "invalid_api_key"))
            .toString()
        val s = start { respond(401, providerBody, mapOf("x-request-id" to "req_header_123")) }
        val options = AiRequestOptions(headers = listOf(AiHeader("X-Session-Id", headerSecret)))
        val r = client().executeCustom("${base(s)}/v1", apiKey, "model-x", WritingToolsTask.PROOFREAD, userText, options = options)
        assertTrue(r.isFailure)
        val e = r.exceptionOrNull()!!
        assertTrue(e is AiServiceException)
        val diag = (e as AiServiceException).diagnostics!!
        assertEquals(401, diag.httpStatus)
        assertEquals("invalid_request_error", diag.errorType)
        assertEquals("req_header_123", diag.requestId)
        assertEquals("model-x", diag.model)
        assertTrue(diag.providerMessage!!.contains("[redacted]"))
        assertTrue(diag.providerMessage!!.length <= 300)
        assertFalse(diag.providerMessage!!.contains(apiKey))
        assertFalse(diag.providerMessage!!.contains(headerSecret))
        assertFalse(diag.providerMessage!!.contains(userText))
        assertFalse(diag.providerMessage!!.contains("leaked-token-123"))
        val formatted = diag.format()
        assertTrue(formatted.contains("HTTP status: 401"))
        assertTrue(formatted.contains("Request ID: req_header_123"))
        assertTrue(formatted.contains("Error type: invalid_request_error"))
        assertFalse(formatted.contains(apiKey) || formatted.contains(headerSecret) || formatted.contains(userText))
        assertEquals(AiErrors.Kind.BAD_KEY, AiErrors.kind(e))
        assertEquals(org.iosclone.keyboard.i18n.tr("Your AI key was rejected. Check it in Keyboard Settings › Writing Tools."), AiErrors.message(e))
        // No secret or user text in any log line either.
        val logs = ShadowLog.getLogs().joinToString("\n") { it.msg + " " + (it.throwable?.message ?: "") }
        assertFalse(logs.contains(apiKey) || logs.contains(headerSecret) || logs.contains(userText))
    }

    @Test fun plainTextErrorBodyIsSanitizedAndCapped() = runBlocking {
        val secret = "sk-anothersecret-abcdef"
        val huge = "bad key $secret " + "detail ".repeat(200)
        val s = start { respond(500, huge) }
        val r = client().executeCustom("${base(s)}/v1", secret, "m", WritingToolsTask.PROOFREAD, "hello")
        val e = r.exceptionOrNull()!!
        assertTrue(e is AiServiceException)
        val diag = (e as AiServiceException).diagnostics!!
        assertEquals(500, diag.httpStatus)
        assertTrue(diag.providerMessage!!.length <= 300)
        assertFalse(diag.providerMessage!!.contains(secret))
        assertEquals(AiErrors.Kind.SERVER, AiErrors.kind(e))
    }

    @Test fun sameOriginRedirectKeepsHeadersButCrossOriginRedirectStops() = runBlocking {
        // Same-origin redirect: the second request keeps credentials and custom headers.
        var movedHeaders: Map<String, String>? = null
        val same = start { req ->
            if (req.path.endsWith("/moved")) {
                movedHeaders = req.headers
                respond(200, ok("moved"))
            } else respond(307, "", mapOf("Location" to "/v1/moved"))
        }
        val options = AiRequestOptions(headers = listOf(AiHeader("X-Session-Id", "sess")))
        val sameResult = client().executeCustom("${base(same)}/v1", "sk-key", "m", WritingToolsTask.PROOFREAD, "hi", options = options)
        assertEquals("moved", sameResult.getOrThrow())
        assertEquals("Bearer sk-key", movedHeaders!!["authorization"])
        assertEquals("sess", movedHeaders!!["x-session-id"])

        // Cross-origin redirect: the other origin is never contacted with credentials.
        val bHits = AtomicInteger()
        val other = start { bHits.incrementAndGet(); respond(200, ok("should not happen")) }
        val a = start { respond(307, "", mapOf("Location" to "${base(other)}/v1/chat/completions")) }
        val cross = client().executeCustom("${base(a)}/v1", "sk-key", "m", WritingToolsTask.PROOFREAD, "hi", options = options)
        assertTrue(cross.isFailure)
        assertEquals(0, bHits.get())
        val e = cross.exceptionOrNull()!!
        assertTrue(e is AiServiceException)
        assertEquals("redirect", (e as AiServiceException).diagnostics?.errorType)
        assertEquals(AiErrors.Kind.REDIRECT, AiErrors.kind(e))
        assertTrue(AiErrors.message(e).contains("redirected"))
    }

    @Test fun testConnectionSendsSyntheticTextAndReportsChecks() = runBlocking {
        var seen: FakeHttpServer.Request? = null
        val s = start { req ->
            seen = req
            if (req.path.endsWith("/models")) respond(200, """{"data":[{"id":"model-x"}]}""")
            else respond(200, ok("OK"))
        }
        val options = AiRequestOptions(headers = listOf(AiHeader("X-Session-Id", "sess")))
        val r = client().testConnection("${base(s)}/v1", "sk-key", "model-x", options).getOrThrow()
        assertEquals(200, r.httpStatus)
        assertEquals("model-x", r.model)
        assertTrue(r.endpoint.endsWith("/v1/chat/completions"))
        val body = JSONObject(seen!!.body)
        assertEquals("Reply with the single word: OK", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("sess", seen!!.headers["x-session-id"])
        assertEquals("Bearer sk-key", seen!!.headers["authorization"])
    }

    @Test fun testConnectionReportsAuthModelAndParsingFailures() = runBlocking {
        val auth = start { respond(401, """{"error":{"message":"Invalid API key","type":"authentication_error"}}""", mapOf("x-request-id" to "req_auth")) }
        val authFail = client().testConnection("${base(auth)}/v1", "bad", "m").exceptionOrNull()!!
        assertEquals(AiErrors.Kind.BAD_KEY, AiErrors.kind(authFail))
        assertEquals(401, (authFail as AiServiceException).diagnostics?.httpStatus)
        assertEquals("req_auth", authFail.diagnostics?.requestId)

        val model = start { respond(404, """{"error":{"message":"model not found","type":"model_not_found"}}""") }
        val modelFail = client().testConnection("${base(model)}/v1", "k", "missing").exceptionOrNull()!!
        assertEquals(AiErrors.Kind.MODEL, AiErrors.kind(modelFail))
        assertEquals(404, (modelFail as AiServiceException).diagnostics?.httpStatus)

        val badJson = start { respond(200, "not json") }
        val parseFail = client().testConnection("${base(badJson)}/v1", "k", "m").exceptionOrNull()!!
        assertEquals("response_parsing", (parseFail as AiServiceException).diagnostics?.errorType)
        assertEquals(AiErrors.Kind.EMPTY, AiErrors.kind(parseFail))

        val empty = start { respond(200, """{"choices":[]}""") }
        val emptyFail = client().testConnection("${base(empty)}/v1", "k", "m").exceptionOrNull()!!
        assertEquals("empty_response", (emptyFail as AiServiceException).diagnostics?.errorType)
        assertEquals(AiErrors.Kind.EMPTY, AiErrors.kind(emptyFail))
    }

    @Test fun readTimeoutIsConfigurable() = runBlocking {
        val s = start {
            Thread.sleep(600)
            respond(200, ok("late"))
        }
        val started = System.currentTimeMillis()
        val r = client().executeCustom(
            "${base(s)}/v1", "", "m", WritingToolsTask.PROOFREAD, "hi",
            options = AiRequestOptions(readTimeoutMs = 150)
        )
        val elapsed = System.currentTimeMillis() - started
        assertTrue(r.isFailure)
        assertEquals(AiErrors.Kind.TIMEOUT, AiErrors.kind(r.exceptionOrNull()!!))
        assertTrue("elapsed $elapsed", elapsed < 550)
    }

    @Test fun secretsStayOutOfBackupsAndShareLinks() {
        val prefs = KeyboardPreferences(ctx)
        prefs.customAiKey = "sk-BACKUPSECRET-123456"
        prefs.customAiHeaders = listOf(AiHeader("X-Session-Id", "HEADER-SECRET-999"))
        prefs.customAiExtraJson = """{"session_token":"EXTRA-SECRET-777"}"""
        val backup = FullBackup.export(ctx).toString()
        val link = ShareSetup.exportJson(ctx).toString()
        assertFalse(backup, "BACKUPSECRET" in backup || "HEADER-SECRET" in backup || "EXTRA-SECRET" in backup)
        assertFalse(link, "BACKUPSECRET" in link || "HEADER-SECRET" in link || "EXTRA-SECRET" in link)
        // Still available to the client configuration.
        assertEquals("HEADER-SECRET-999", prefs.customAiHeaders.first().value)
        assertEquals(3, prefs.aiSensitiveValues().count { it.contains("SECRET", true) || it.contains("secret", true) || it.contains("HEADER") || it.contains("EXTRA") })
    }

    @Test fun requestIdHeaderIsParsedFromErrorResponses() = runBlocking {
        val s = start {
            respond(429, """{"error":{"message":"Too many requests"}}""", mapOf("request-id" to "req_rate_777"))
        }
        val r = client().executeCustom("${base(s)}/v1", "k", "m", WritingToolsTask.PROOFREAD, "hi")
        val diag = (r.exceptionOrNull() as AiServiceException).diagnostics
        assertNotNull(diag)
        assertEquals(429, diag!!.httpStatus)
        assertEquals("req_rate_777", diag.requestId)
        assertEquals(AiErrors.Kind.RATE_LIMIT, AiErrors.kind(r.exceptionOrNull()!!))
    }
}
