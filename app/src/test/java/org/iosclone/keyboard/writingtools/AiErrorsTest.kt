package org.iosclone.keyboard.writingtools

import org.iosclone.keyboard.writingtools.AiErrors.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every AI failure maps to a friendly message; raw HTTP bodies never reach the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiErrorsTest {
    private fun k(e: Throwable) = AiErrors.kind(e)

    @Test fun mapsEveryKind() {
        assertEquals(Kind.OFFLINE, k(GeminiWritingToolsClient.NoInternetException()))
        assertEquals(Kind.OFFLINE, k(java.net.UnknownHostException("api.openai.com")))
        assertEquals(Kind.UNREACHABLE, k(GeminiWritingToolsClient.NoInternetException("Couldn't reach http://10.0.0.2:11434/v1. Check the address.")))
        assertEquals(Kind.UNREACHABLE, k(java.net.ConnectException("refused")))
        assertEquals(Kind.NO_KEY, k(GeminiWritingToolsClient.MissingApiKeyException()))
        assertEquals(Kind.BAD_KEY, k(RuntimeException("Invalid Gemini API Key (HTTP 400). Please verify your key.")))
        assertEquals(Kind.BAD_KEY, k(Exception("The AI service answered 401: Incorrect API key provided")))
        assertEquals(Kind.RATE_LIMIT, k(RuntimeException("Gemini rate limit exceeded. Please wait a moment.")))
        assertEquals(Kind.RATE_LIMIT, k(Exception("The AI service answered 429: Too many requests")))
        assertEquals(Kind.QUOTA, k(Exception("The AI service answered 402: insufficient_quota")))
        assertEquals(Kind.MODEL, k(RuntimeException("Model gemini-9 not found (HTTP 404).")))
        assertEquals(Kind.SERVER, k(Exception("The AI service answered 503: overloaded")))
        assertEquals(Kind.SERVER, k(org.json.JSONException("Unterminated object")))
        assertEquals(Kind.TIMEOUT, k(java.net.SocketTimeoutException("Read timed out")))
        assertEquals(Kind.SECURE, k(javax.net.ssl.SSLHandshakeException("bad cert")))
        assertEquals(Kind.BLOCKED, k(Exception("Response blocked: SAFETY")))
        assertEquals(Kind.EMPTY, k(Exception("The AI service sent an empty answer.")))
        assertEquals(Kind.OTHER, k(IllegalStateException("weird")))
    }

    @Test fun diagnosticsDriveKindWithoutEnteringTheFriendlyMessage() {
        val redirect = AiServiceException("redirect", AiDiagnostics(httpStatus = 307, errorType = "redirect"))
        assertEquals(Kind.REDIRECT, k(redirect))
        assertTrue(AiErrors.message(redirect).contains("redirected"))
        val auth = AiServiceException("401", AiDiagnostics(httpStatus = 401, providerMessage = "Invalid API key", requestId = "req_auth"))
        assertEquals(Kind.BAD_KEY, k(auth))
        assertFalse(AiErrors.message(auth).contains("req_auth") || AiErrors.message(auth).contains("Invalid API key"))
        val parse = AiServiceException("unreadable", AiDiagnostics(httpStatus = 200, errorType = "response_parsing"))
        assertEquals(Kind.EMPTY, k(parse))
        val server = AiServiceException("500", AiDiagnostics(httpStatus = 500, providerMessage = "overloaded"))
        assertEquals(Kind.SERVER, k(server))
    }

    @Test fun messagesNeverEchoServerText() {
        val raw = "{\"error\":{\"message\":\"secret internal stack trace\"}}"
        for (e in listOf(Exception("The AI service answered 500: $raw"), Exception("Gemini request failed (HTTP 418): $raw"), Exception(raw))) {
            val m = AiErrors.message(e)
            assertFalse(m, "secret" in m || "{" in m)
        }
    }
}
