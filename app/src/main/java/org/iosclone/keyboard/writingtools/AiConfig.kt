package org.iosclone.keyboard.writingtools

import org.iosclone.keyboard.i18n.tr
import org.json.JSONArray
import org.json.JSONObject

/**
 * Optional configuration for the user's own OpenAI-compatible AI service:
 * extra headers, request parameters, provider JSON fields and timeouts.
 * Header values are treated as secrets: never logged, never shown in diagnostics.
 */
data class AiHeader(val name: String, val value: String) {
    companion object {
        private val NAME = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$")
        private val RESERVED = setOf("host", "content-length", "connection", "transfer-encoding", "upgrade", "proxy-authorization")

        fun isAllowedName(name: String): Boolean = NAME.matches(name) && name.lowercase() !in RESERVED

        fun fromJsonArray(json: String): List<AiHeader> = try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val h = AiHeader(o.optString("name").trim(), o.optString("value"))
                h.takeIf { isAllowedName(it.name) && it.value.isNotEmpty() && it.value.none { c -> c == '\r' || c == '\n' } }
            }
        } catch (_: Exception) { emptyList() }

        fun toJsonArray(headers: List<AiHeader>): String {
            val arr = JSONArray()
            for (h in headers) {
                if (!isAllowedName(h.name) || h.value.isEmpty() || h.value.any { it == '\r' || it == '\n' }) continue
                arr.put(JSONObject().put("name", h.name).put("value", h.value))
            }
            return arr.toString()
        }
    }
}

data class AiRequestOptions(
    val headers: List<AiHeader> = emptyList(),
    /** null = omit; the default keeps the old 0.3 temperature for existing presets. */
    val temperature: Double? = DEFAULT_TEMPERATURE,
    val maxOutputTokens: Int? = null,
    val reasoningEffort: String? = null,
    val extraJson: JSONObject? = null,
    val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) {
    /** Strings that must never appear in diagnostics or logs. */
    fun sensitiveValues(): List<String> {
        val out = ArrayList<String>()
        for (h in headers) if (h.value.length >= 3) out += h.value
        fun collect(o: JSONObject) {
            for (k in o.keys()) {
                when (val v = o.opt(k)) {
                    is String -> if (v.length >= 3) out += v
                    is JSONObject -> collect(v)
                    is JSONArray -> for (i in 0 until v.length()) when (val e = v.opt(i)) {
                        is String -> if (e.length >= 3) out += e
                        is JSONObject -> collect(e)
                    }
                }
            }
        }
        extraJson?.let(::collect)
        return out.distinct()
    }

    companion object {
        const val DEFAULT_TEMPERATURE = 0.3
        const val DEFAULT_CONNECT_TIMEOUT_MS = 12_000
        const val DEFAULT_READ_TIMEOUT_MS = 60_000
        const val MIN_TIMEOUT_SEC = 1
        const val MAX_TIMEOUT_SEC = 300
    }
}

/** Sanitized details for an AI failure. Never contains keys, headers, prompts or selected text. */
data class AiDiagnostics(
    val httpStatus: Int? = null,
    val providerMessage: String? = null,
    val errorType: String? = null,
    val requestId: String? = null,
    val endpoint: String? = null,
    val model: String? = null,
) {
    fun format(): String {
        val lines = ArrayList<String>()
        httpStatus?.let { lines += tr("HTTP status: {0}").replace("{0}", it.toString()) }
        endpoint?.takeIf { it.isNotBlank() }?.let { lines += tr("Endpoint: {0}").replace("{0}", it) }
        model?.takeIf { it.isNotBlank() }?.let { lines += tr("Model: {0}").replace("{0}", it) }
        errorType?.takeIf { it.isNotBlank() }?.let { lines += tr("Error type: {0}").replace("{0}", it) }
        providerMessage?.takeIf { it.isNotBlank() }?.let { lines += tr("Provider message: {0}").replace("{0}", it) }
        requestId?.takeIf { it.isNotBlank() }?.let { lines += tr("Request ID: {0}").replace("{0}", it) }
        return lines.joinToString("\n")
    }

    companion object {
        /** Diagnostics for failures that are not already an [AiServiceException]. */
        fun from(e: Throwable, secrets: List<String> = emptyList()): AiDiagnostics? {
            if (e is AiServiceException) return e.diagnostics
            val type = when (e) {
                is GeminiWritingToolsClient.MissingApiKeyException -> "missing_config"
                is GeminiWritingToolsClient.NoInternetException ->
                    if ((e.message ?: "").contains("Couldn't reach", true)) "unreachable" else "offline"
                is java.net.SocketTimeoutException -> "timeout"
                is java.net.UnknownHostException -> "dns"
                is java.net.ConnectException -> "connection_refused"
                is javax.net.ssl.SSLException -> "tls"
                is org.json.JSONException -> "response_parsing"
                else -> {
                    val m = e.message ?: ""
                    if (m.startsWith("The AI service sent an empty answer", true)) "empty_response"
                    else if (m.startsWith("The AI service sent an unreadable answer", true)) "response_parsing"
                    else return null
                }
            }
            val msg = when (e) {
                is GeminiWritingToolsClient.MissingApiKeyException,
                is GeminiWritingToolsClient.NoInternetException,
                is java.net.SocketTimeoutException -> e.message?.let { AiSanitizer.scrub(it, secrets, 300) }
                else -> null
            }
            return AiDiagnostics(errorType = type, providerMessage = msg)
        }
    }
}

/** An AI failure with safe, expandable diagnostic details. */
class AiServiceException(
    message: String,
    val diagnostics: AiDiagnostics? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** A successful synthetic Test Connection result. */
data class AiTestResult(val httpStatus: Int, val endpoint: String, val model: String)

/** Scrubs provider text so diagnostics never include keys, secrets, prompts or raw bodies. */
object AiSanitizer {
    private val BEARER = Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{4,}")
    private val KEY_PATTERNS = listOf(
        Regex("\\bAIza[0-9A-Za-z_-]{8,}\\b"),
        Regex("\\bsk-[A-Za-z0-9_-]{8,}\\b"),
        Regex("\\bsk-or-[A-Za-z0-9_-]{8,}\\b"),
        Regex("\\bgsk_[A-Za-z0-9_-]{8,}\\b"),
        Regex("\\b(?:ghp|gho|github_pat)_[A-Za-z0-9_]{8,}\\b"),
    )
    private val PARAM_PATTERNS = listOf(
        Regex("(?i)((?:api[_-]?key|apikey|access[_-]?token|token|secret|password|passwd|authorization|x-api-key)\\s*[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"',;}]+"),
        Regex("(?i)([?&](?:api[_-]?key|key|token|access_token|secret)=)[^&\\s#]+"),
    )

    fun scrub(text: String, secrets: Collection<String> = emptyList(), maxLength: Int = 300): String {
        var s = text
        for (secret in secrets) {
            if (secret.length >= 3 && s.contains(secret)) s = s.replace(secret, "[redacted]")
        }
        s = BEARER.replace(s, "$1[redacted]")
        for (re in KEY_PATTERNS) s = re.replace(s, "[redacted]")
        for (re in PARAM_PATTERNS) s = re.replace(s) { m ->
            val prefix = m.groupValues.getOrNull(1).orEmpty()
            prefix + "[redacted]"
        }
        s = s.replace(Regex("\\s+"), " ").trim()
        return if (s.length > maxLength) s.take((maxLength - 1).coerceAtLeast(0)) + "…" else s
    }

    /** Origin + path only: no query string and no credentials in the URL. */
    fun sanitizeEndpoint(url: String): String = try {
        val u = java.net.URL(url.trim())
        val port = if (u.port != -1) ":${u.port}" else ""
        val path = u.path.orEmpty().ifBlank { "" }
        "${u.protocol}://${u.host}$port$path"
    } catch (_: Exception) {
        url.substringBefore('?').substringBefore('#').let { s ->
            if (s.contains('@')) s.substringAfterLast('@').let { tail -> s.substringBefore("://").let { p -> "$p://$tail" } } else s
        }
    }
}
