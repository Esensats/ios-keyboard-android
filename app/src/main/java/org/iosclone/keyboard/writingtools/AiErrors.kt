package org.iosclone.keyboard.writingtools

import org.iosclone.keyboard.i18n.tr

/**
 * Every AI error as a short, human message (1.6.0): Writing Tools, model lists, and any
 * other AI call show these instead of raw HTTP bodies. Unknown errors get a calm generic
 * line; the on-device tools are always offered next to it.
 */
object AiErrors {
    enum class Kind { OFFLINE, NO_KEY, BAD_KEY, RATE_LIMIT, QUOTA, MODEL, SERVER, TIMEOUT, SECURE, BLOCKED, EMPTY, UNREACHABLE, REDIRECT, OTHER }

    fun kind(e: Throwable): Kind {
        if (e is AiServiceException && e.diagnostics != null) {
            val d = e.diagnostics
            val status = d.httpStatus
            val type = (d.errorType ?: "").lowercase()
            val combined = listOfNotNull(d.errorType, d.providerMessage).joinToString(" ").lowercase()
            return when {
                type == "redirect" -> Kind.REDIRECT
                status == 401 || status == 403 || "invalid_api_key" in combined || "authentication_error" in combined ||
                    "unauthorized" in combined || "invalid api key" in combined || "incorrect api key" in combined ||
                    "api key" in combined && ("invalid" in combined || "incorrect" in combined || "rejected" in combined) -> Kind.BAD_KEY
                status == 429 || "rate_limit" in combined || "rate limit" in combined || "too many requests" in combined ||
                    "resource_exhausted" in combined -> Kind.RATE_LIMIT
                status == 402 || "insufficient_quota" in combined || "quota" in combined || "billing" in combined -> Kind.QUOTA
                status == 404 || "model_not_found" in combined || "model not found" in combined || "not found" in combined ||
                    "does not exist" in combined || "unknown model" in combined || "model" in combined && "invalid" in combined -> Kind.MODEL
                type == "timeout" -> Kind.TIMEOUT
                type == "response_parsing" || type == "empty_response" || "empty" in combined || "unreadable" in combined -> Kind.EMPTY
                type == "unreachable" -> Kind.UNREACHABLE
                type == "offline" || type == "dns" -> Kind.OFFLINE
                status != null && status >= 500 -> Kind.SERVER
                status != null && status >= 400 -> Kind.BAD_KEY.takeIf { "key" in combined || "auth" in combined } ?: Kind.OTHER
                type == "tls" -> Kind.SECURE
                else -> Kind.OTHER
            }
        }
        val m = (e.message ?: "").lowercase()
        val code = Regex("\\b(4\\d\\d|5\\d\\d)\\b").find(m)?.value?.toIntOrNull()
        return when {
            e is GeminiWritingToolsClient.MissingApiKeyException -> Kind.NO_KEY
            e is java.net.SocketTimeoutException || "timeout" in m || "timed out" in m -> Kind.TIMEOUT
            e is javax.net.ssl.SSLException || e is java.security.cert.CertificateException -> Kind.SECURE
            e is GeminiWritingToolsClient.NoInternetException && ("couldn't reach" in m) -> Kind.UNREACHABLE
            e is GeminiWritingToolsClient.NoInternetException || e is java.net.UnknownHostException -> Kind.OFFLINE
            e is java.net.ConnectException -> Kind.UNREACHABLE
            "api_key_invalid" in m || "invalid" in m && "key" in m || "rejected" in m || code == 401 || code == 403 -> Kind.BAD_KEY
            code == 402 || "insufficient_quota" in m || "billing" in m || "quota" in m && "exceeded" in m && code != 429 -> Kind.QUOTA
            code == 429 || "rate limit" in m || "resource_exhausted" in m -> Kind.RATE_LIMIT
            code == 404 || "not found" in m || "model" in m && "does not exist" in m -> Kind.MODEL
            code != null && code >= 500 || "overloaded" in m || "unavailable" in m -> Kind.SERVER
            "safety" in m || "blocked" in m -> Kind.BLOCKED
            "empty" in m || "no text came back" in m || "unreadable" in m -> Kind.EMPTY
            e is org.json.JSONException -> Kind.SERVER
            else -> Kind.OTHER
        }
    }

    fun message(e: Throwable): String = tr(when (kind(e)) {
        Kind.OFFLINE -> "You’re offline. Connect to the internet, or use the on-device tools."
        Kind.NO_KEY -> "Set up an AI key first (Keyboard Settings › Writing Tools), or use the on-device tools."
        Kind.BAD_KEY -> "Your AI key was rejected. Check it in Keyboard Settings › Writing Tools."
        Kind.RATE_LIMIT -> "The AI service is busy with your key right now. Try again in a minute."
        Kind.QUOTA -> "Your AI key has no credit or quota left. Check your plan with the provider."
        Kind.MODEL -> "That AI model isn’t available any more. Pick another model in Keyboard Settings."
        Kind.SERVER -> "The AI service is having trouble right now. Try again in a moment."
        Kind.TIMEOUT -> "The AI service took too long to answer. Try again."
        Kind.SECURE -> "Couldn’t make a secure connection to the AI service. Check the address and your network."
        Kind.BLOCKED -> "The AI service declined to answer this text. Try rewording it, or use the on-device tools."
        Kind.EMPTY -> "No text came back. Try again."
        Kind.UNREACHABLE -> "Couldn’t reach the AI service. Check the address and your connection."
        Kind.REDIRECT -> "The AI service redirected to a different address. Put the final address in Keyboard Settings › AI Service."
        Kind.OTHER -> "The AI service couldn’t answer right now. Try again, or use the on-device tools."
    })
}
