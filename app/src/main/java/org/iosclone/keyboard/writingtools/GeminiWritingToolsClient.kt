package org.iosclone.keyboard.writingtools

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Production Google Gemini API Client for Apple Intelligence Writing Tools.
 * Uses lightweight, battery-efficient HTTP requests to Google's fast Flash-Lite model.
 */
class GeminiWritingToolsClient(private val context: Context) {

    companion object {
        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
        /** Overridable for tests. */
        @Volatile var baseUrl = "https://generativelanguage.googleapis.com"
        val FALLBACK_MODELS = listOf("gemini-flash-lite-latest", "gemini-flash-latest", "gemini-2.5-flash-lite", "gemini-2.5-flash")
    }

    private val tag = "GeminiWritingTools"
    /** Tests run without Android's connectivity service. */
    var skipNetworkCheck = false

    class NoInternetException(message: String = "No internet connection. Please connect to the internet.", cause: Throwable? = null) : Exception(message, cause)
    class MissingApiKeyException(message: String = "Please set up your Google Gemini API Key first.") : Exception(message)

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                   caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } else {
            @Suppress("DEPRECATION")
            val netInfo = cm.activeNetworkInfo
            @Suppress("DEPRECATION")
            return netInfo != null && netInfo.isConnected
        }
    }

    suspend fun executeTask(
        apiKey: String,
        model: String,
        task: WritingToolsTask,
        text: String,
        instruction: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(MissingApiKeyException())
        }

        if (!skipNetworkCheck && !isNetworkAvailable()) {
            return@withContext Result.failure(NoInternetException())
        }

        val prompt = buildPrompt(task, text, instruction)
        try {
        // Google retires dated model names regularly; the "-latest" aliases keep working.
        val models = (listOf(model) + FALLBACK_MODELS).filter { it.isNotBlank() }.distinct()
        var last: Exception? = null
        for (m in models) {
            try {
                return@withContext Result.success(cleanResponse(callGeminiApi(apiKey, m, prompt)))
            } catch (e: Exception) {
                last = e
                // Only move on to the next model when this one doesn't exist / isn't served.
                if (e.message?.contains("404") != true && e.message?.contains("not found", true) != true) break
            }
        }
        Log.e(tag, "Gemini API call failed", last)
        Result.failure(last ?: RuntimeException("Gemini request failed"))
        } catch (e: Throwable) {
            // Anything unexpected (bad JSON, odd network errors) is still a clean failure.
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Your own AI service (Settings › AI Service): any OpenAI-compatible chat endpoint,
     * e.g. https://api.openai.com/v1, OpenRouter, Groq, or a local LM Studio / Ollama
     * server (http://192.168.1.20:11434/v1). The key is optional for local servers.
     */
    suspend fun executeCustom(
        baseUrl: String,
        apiKey: String,
        model: String,
        task: WritingToolsTask,
        text: String,
        instruction: String = "",
        options: AiRequestOptions = AiRequestOptions()
    ): Result<String> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || model.isBlank()) return@withContext Result.failure(MissingApiKeyException("Set the server address and model in Keyboard Settings › AI Service."))
        val prompt = buildPrompt(task, text, instruction)
        val safeEndpoint = AiSanitizer.sanitizeEndpoint(baseUrl)
        try {
            Result.success(cleanResponse(callOpenAiCompatible(baseUrl, apiKey, model, prompt, options,
                userSensitive = listOf(text, instruction)).content))
        } catch (e: java.net.ConnectException) {
            Result.failure(NoInternetException("Couldn't reach $safeEndpoint. Check the address and that the server is running.", e))
        } catch (e: java.net.UnknownHostException) {
            Result.failure(NoInternetException("Couldn't reach $safeEndpoint. Check the address and your connection.", e))
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Test Connection: sends a tiny synthetic chat request (never the user's text) and checks
     * the address, authentication, model and response parsing.
     */
    suspend fun testConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
        options: AiRequestOptions = AiRequestOptions()
    ): Result<AiTestResult> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || model.isBlank()) return@withContext Result.failure(MissingApiKeyException("Set the server address and model in Keyboard Settings › AI Service."))
        val safeEndpoint = AiSanitizer.sanitizeEndpoint(baseUrl)
        try {
            val prompt = "Reply with the single word: OK"
            val completion = callOpenAiCompatible(baseUrl, apiKey, model, prompt, options)
            Result.success(AiTestResult(completion.status, AiSanitizer.sanitizeEndpoint(baseUrl.trimEnd('/') + "/chat/completions"), model))
        } catch (e: java.net.ConnectException) {
            Result.failure(NoInternetException("Couldn't reach $safeEndpoint. Check the address and that the server is running.", e))
        } catch (e: java.net.UnknownHostException) {
            Result.failure(NoInternetException("Couldn't reach $safeEndpoint. Check the address and your connection.", e))
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Models this key can use right now, straight from the provider (so retired ones never show):
     * Gemini's ListModels, or GET /models on any OpenAI-compatible server (OpenAI, Groq,
     * OpenRouter, Mistral, Ollama, LM Studio …). Best first.
     */
    suspend fun listModels(
        provider: String,
        apiKey: String,
        baseUrl: String = "",
        options: AiRequestOptions = AiRequestOptions()
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val out = if (provider == "gemini") {
                if (apiKey.isBlank()) return@withContext Result.failure(MissingApiKeyException())
                val names = ArrayList<String>()
                var page: String? = null
                do {
                    val q = "$baseUrl".ifBlank { Companion.baseUrl } + "/v1beta/models?pageSize=200&key=" +
                        java.net.URLEncoder.encode(apiKey, "UTF-8") + (page?.let { "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
                    val o = JSONObject(httpGet(q, null))
                    val arr = o.optJSONArray("models") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val m = arr.getJSONObject(i)
                        val methods = m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
                        val name = m.optString("name").removePrefix("models/")
                        // Text models only (no embeddings, image, audio-only or TTS models).
                        if ("generateContent" in methods && name.startsWith("gemini") &&
                            listOf("embedding", "image", "tts", "audio", "live", "vision").none { name.contains(it) }) names += name
                    }
                    page = o.optString("nextPageToken").takeIf { it.isNotBlank() }
                } while (page != null)
                names.distinct().sortedWith(compareBy<String>({ !it.contains("flash") }, { it.contains("preview") || it.contains("exp") }, { !it.endsWith("latest") }).thenByDescending { it })
            } else {
                if (baseUrl.isBlank()) return@withContext Result.failure(MissingApiKeyException("Set the server address first."))
                val endpoint = AiSanitizer.sanitizeEndpoint(baseUrl.trimEnd('/') + "/models")
                val headers = openAiHeaders(apiKey.takeIf { it.isNotBlank() }, options, hasBody = false)
                val res = executeHttpRequest(baseUrl.trimEnd('/') + "/models", "GET", null, headers, options)
                if (res.code !in 200..299) {
                    val secrets = (options.sensitiveValues() + listOfNotNull(apiKey.takeIf { it.isNotBlank() })).filter { it.length >= 3 }
                    val parsed = parseProviderError(res.body)
                    val diag = AiDiagnostics(
                        httpStatus = res.code,
                        providerMessage = (parsed.message ?: res.body.takeIf { it.isNotBlank() })?.let { AiSanitizer.scrub(it, secrets, 300) },
                        errorType = parsed.type?.let { AiSanitizer.scrub(it, secrets, 80) } ?: "HTTP ${res.code}",
                        requestId = (requestIdFromHeaders(res.headers) ?: parsed.requestId)?.let { AiSanitizer.scrub(it, secrets, 100) },
                        endpoint = endpoint,
                    )
                    if (res.code == 401 || res.code == 403) throw AiServiceException("The key was rejected (HTTP ${res.code}). Check it and try again.", diag)
                    throw AiServiceException("The AI service answered ${res.code}: ${diag.providerMessage.orEmpty()}", diag)
                }
                val o = JSONObject(res.body)
                val arr = o.optJSONArray("data") ?: o.optJSONArray("models") ?: JSONArray()
                val ids = (0 until arr.length()).mapNotNull { i ->
                    val m = arr.optJSONObject(i) ?: return@mapNotNull null
                    m.optString("id").ifBlank { m.optString("name") }.takeIf { it.isNotBlank() }
                }
                // Skip models that can't chat (embeddings, speech, images, moderation).
                ids.filter { id -> listOf("embed", "whisper", "tts", "dall-e", "moderation", "transcribe", "image", "audio", "realtime", "guard")
                    .none { id.contains(it, ignoreCase = true) } }
                    .distinct()
                    .sortedWith(compareBy<String> { !it.endsWith(":free") }.thenBy { it.lowercase() })
            }
            if (out.isEmpty()) Result.failure(Exception("The service didn't list any models."))
            else Result.success(out)
        } catch (e: java.net.UnknownHostException) {
            Result.failure(NoInternetException(cause = e))
        } catch (e: java.io.IOException) {
            val target = if (provider == "gemini") "Google" else AiSanitizer.sanitizeEndpoint(baseUrl)
            Result.failure(NoInternetException("Couldn't reach {0}. Check the address and your connection.".replace("{0}", target), e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun httpGet(url: String, bearer: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                if (code == 401 || code == 403) throw Exception("The key was rejected (HTTP $code). Check it and try again.")
                throw Exception("The AI service answered {0}: {1}".replace("{0}", code.toString()).replace("{1}", body.take(160)))
            }
            return body
        } finally { conn.disconnect() }
    }

    private data class AiCompletion(val status: Int, val content: String)
    private data class HttpResult(val code: Int, val body: String, val headers: Map<String, String>)
    private data class ParsedProviderError(val message: String?, val type: String?, val requestId: String?)

    /** Builds the OpenAI-compatible chat request body. Unset optional fields are left out. */
    internal fun buildOpenAiRequestBody(model: String, prompt: String, options: AiRequestOptions): JSONObject {
        val body = JSONObject()
        options.extraJson?.let { extra ->
            for (k in extra.keys()) {
                if (k == "model" || k == "messages") continue
                body.put(k, extra.opt(k))
            }
        }
        body.put("model", model)
        body.put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        options.temperature?.let { body.put("temperature", it) }
        options.maxOutputTokens?.takeIf { it > 0 }?.let { body.put("max_tokens", it) }
        options.reasoningEffort?.trim()?.takeIf { it.isNotEmpty() }?.let { body.put("reasoning_effort", it) }
        return body
    }

    /** Request headers: defaults first, then the user's extra headers (values never logged). */
    private fun openAiHeaders(apiKey: String?, options: AiRequestOptions, hasBody: Boolean): List<Pair<String, String>> {
        val map = LinkedHashMap<String, String>()
        fun put(name: String, value: String) {
            map.keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let { map.remove(it) }
            map[name] = value
        }
        put("Accept", "application/json")
        if (hasBody) put("Content-Type", "application/json; charset=UTF-8")
        if (!apiKey.isNullOrBlank()) put("Authorization", "Bearer ${apiKey.trim()}")
        for (h in options.headers) {
            val name = h.name.trim()
            if (!AiHeader.isAllowedName(name) || h.value.isEmpty() || h.value.any { it == '\r' || it == '\n' }) continue
            put(name, h.value)
        }
        return map.map { it.key to it.value }
    }

    /** One HTTP request with same-origin redirects only (credentials never leave the origin). */
    private fun executeHttpRequest(
        initialUrl: String,
        method: String,
        body: ByteArray?,
        headers: List<Pair<String, String>>,
        options: AiRequestOptions
    ): HttpResult {
        val safe = AiSanitizer.sanitizeEndpoint(initialUrl)
        var url = try { URL(initialUrl) } catch (e: Exception) {
            throw NoInternetException("Couldn't reach $safe. Check the address and your connection.", e)
        }
        if (url.protocol !in listOf("http", "https") || url.host.isNullOrBlank()) {
            throw NoInternetException("Couldn't reach $safe. Check the address and your connection.")
        }
        var redirects = 0
        while (true) {
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = options.connectTimeoutMs.coerceAtLeast(1)
                readTimeout = options.readTimeoutMs.coerceAtLeast(1)
                setRequestProperty("Accept-Encoding", "identity")
                for ((n, v) in headers) setRequestProperty(n, v)
                doInput = true
                if (body != null) doOutput = true
            }
            try {
                if (body != null) conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                if (code in 300..399 && code != 304) {
                    val location = conn.getHeaderField("Location")
                    if (!location.isNullOrBlank() && redirects < 3) {
                        val next = URL(url, location)
                        if (!sameOrigin(url, next)) {
                            throw AiServiceException(
                                "The AI service redirected to another address.",
                                AiDiagnostics(
                                    httpStatus = code,
                                    errorType = "redirect",
                                    endpoint = AiSanitizer.sanitizeEndpoint(next.toString()),
                                )
                            )
                        }
                        url = next
                        redirects++
                        continue
                    }
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = readBodyCapped(stream)
                val headersMap = HashMap<String, String>()
                for ((k, v) in conn.headerFields) if (k != null) headersMap[k.lowercase()] = v.joinToString(", ")
                return HttpResult(code, text, headersMap)
            } finally { conn.disconnect() }
        }
    }

    private fun sameOrigin(a: URL, b: URL): Boolean {
        fun port(u: URL) = if (u.port != -1) u.port else if (u.protocol == "https") 443 else 80
        return a.protocol.equals(b.protocol, true) && a.host.equals(b.host, true) && port(a) == port(b)
    }

    private fun readBodyCapped(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(stream, "UTF-8")).use { r ->
            val buf = CharArray(4096)
            while (sb.length < 64 * 1024) {
                val n = r.read(buf)
                if (n < 0) break
                sb.append(buf, 0, minOf(n, 64 * 1024 - sb.length))
            }
        }
        return sb.toString()
    }

    private fun parseProviderError(body: String): ParsedProviderError {
        if (body.isBlank()) return ParsedProviderError(null, null, null)
        val root = try { JSONObject(body) } catch (_: Exception) { return ParsedProviderError(null, null, null) }
        fun str(o: JSONObject, vararg keys: String): String? {
            for (k in keys) {
                val v = o.opt(k)
                if (v != null && v != JSONObject.NULL) {
                    val s = v.toString().trim()
                    if (s.isNotEmpty()) return s
                }
            }
            return null
        }
        var msg: String? = null
        var type: String? = null
        var reqId: String? = null
        when (val err = root.opt("error")) {
            is JSONObject -> {
                msg = str(err, "message", "detail", "error_description")
                type = str(err, "type", "status", "code")
                reqId = str(err, "request_id", "requestId")
            }
            is String -> msg = err.trim().takeIf { it.isNotEmpty() }
        }
        if (msg == null) msg = str(root, "message", "detail", "error_description")
        if (type == null) type = str(root, "type")
        if (reqId == null) reqId = str(root, "request_id", "requestId")
        return ParsedProviderError(msg, type, reqId)
    }

    private fun requestIdFromHeaders(headers: Map<String, String>): String? {
        val names = listOf("x-request-id", "request-id", "openai-request-id", "anthropic-request-id",
            "x-amzn-requestid", "x-amz-request-id", "cf-ray", "x-trace-id")
        for (n in names) headers[n]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }

    private fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        options: AiRequestOptions,
        userSensitive: List<String> = emptyList()
    ): AiCompletion {
        val fullUrl = baseUrl.trimEnd('/') + "/chat/completions"
        val endpoint = AiSanitizer.sanitizeEndpoint(fullUrl)
        val secrets = (listOf(apiKey) + options.sensitiveValues() + prompt + userSensitive)
            .filter { it.length >= 3 }.distinct()
        val body = buildOpenAiRequestBody(model, prompt, options).toString().toByteArray(Charsets.UTF_8)
        val headers = openAiHeaders(apiKey.takeIf { it.isNotBlank() }, options, hasBody = true)
        val res = executeHttpRequest(fullUrl, "POST", body, headers, options)
        val requestId = requestIdFromHeaders(res.headers)
        if (res.code !in 200..299) {
            val parsed = parseProviderError(res.body)
            val safeMessage = (parsed.message ?: res.body.takeIf { it.isNotBlank() })
                ?.let { AiSanitizer.scrub(it, secrets, 300) }
            val safeType = parsed.type?.let { AiSanitizer.scrub(it, secrets, 80) } ?: "HTTP ${res.code}"
            val safeReqId = (requestId ?: parsed.requestId)?.let { AiSanitizer.scrub(it, secrets, 100) }
            throw AiServiceException(
                "The AI service answered ${res.code}",
                AiDiagnostics(res.code, safeMessage, safeType, safeReqId, endpoint, model)
            )
        }
        val json = try { JSONObject(res.body) } catch (_: Exception) {
            throw AiServiceException(
                "The AI service sent an unreadable answer.",
                AiDiagnostics(res.code, null, "response_parsing", requestId?.let { AiSanitizer.scrub(it, secrets, 100) }, endpoint, model)
            )
        }
        val content = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
        if (content.isNullOrBlank()) {
            throw AiServiceException(
                "The AI service sent an empty answer.",
                AiDiagnostics(res.code, null, "empty_response", requestId?.let { AiSanitizer.scrub(it, secrets, 100) }, endpoint, model)
            )
        }
        return AiCompletion(res.code, content)
    }

    private fun callGeminiApi(apiKey: String, model: String, prompt: String): String {
        val endpoint = "$baseUrl/v1beta/models/$model:generateContent"
        val url = URL(endpoint)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            // Key in a header, not the URL (keeps it out of proxy / server logs).
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 12000
            readTimeout = 20000
            doInput = true
            doOutput = true
        }

        val requestJson = JSONObject().apply {
            val contentsArray = JSONArray()
            val contentObj = JSONObject().apply {
                val partsArray = JSONArray()
                partsArray.put(JSONObject().apply { put("text", prompt) })
                put("parts", partsArray)
            }
            contentsArray.put(contentObj)
            put("contents", contentsArray)

            val genConfig = JSONObject().apply {
                put("temperature", 0.3)
                put("maxOutputTokens", 2048)
            }
            put("generationConfig", genConfig)
        }

        OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
            writer.write(requestJson.toString())
            writer.flush()
        }

        val responseCode = conn.responseCode
        if (responseCode == HttpURLConnection.HTTP_OK) {
            val responseText = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }
            val root = JSONObject(responseText)
            val candidates = root.optJSONArray("candidates")
            if (candidates != null && candidates.length() > 0) {
                val firstCandidate = candidates.getJSONObject(0)
                val content = firstCandidate.optJSONObject("content")
                val parts = content?.optJSONArray("parts")
                if (parts != null && parts.length() > 0) {
                    return parts.getJSONObject(0).optString("text", "")
                }
            }
            return ""
        } else {
            val errorBody = try {
                BufferedReader(InputStreamReader(conn.errorStream ?: conn.inputStream, "UTF-8")).use { it.readText() }
            } catch (_: Exception) { "" }

            val errorMsg = when {
                errorBody.contains("API_KEY_INVALID") || responseCode == 401 || responseCode == 403 -> "Invalid Gemini API Key (HTTP $responseCode). Please verify your key."
                responseCode == 429 || errorBody.contains("RESOURCE_EXHAUSTED") -> "Gemini rate limit exceeded. Please wait a moment."
                responseCode == 404 -> "Model $model not found (HTTP 404)."
                else -> "Gemini request failed (HTTP $responseCode): $errorBody"
            }
            throw RuntimeException(errorMsg)
        }
    }

    private fun buildPrompt(task: WritingToolsTask, text: String, instruction: String): String {
        return when (task) {
            WritingToolsTask.PROOFREAD ->
                "You are a careful proofreader. Fix spelling, grammar, punctuation, capitalisation and word-choice mistakes " +
                    "(its/it's, your/you're, their/there/they're, then/than, a/an, verb forms, agreement) in the text below. " +
                    "Change only what is wrong: keep the author's words, tone, slang, emoji, names, links, line breaks and formatting. " +
                    "Don't rephrase sentences that are already correct. If nothing is wrong, return the text unchanged. " +
                    "Return ONLY the corrected text, with no introduction, notes or quotes:\n\n$text"

            WritingToolsTask.REWRITE ->
                "You are Apple Intelligence Writing Tools. Rewrite the following text to improve clarity, flow, and natural phrasing while keeping the core message intact. Return ONLY the rewritten text with no preamble or quotes:\n\n$text"

            WritingToolsTask.FRIENDLY ->
                "You are Apple Intelligence Writing Tools. Rewrite the following text in a warm, friendly, polite, and approachable tone. Return ONLY the rewritten text with no preamble or quotes:\n\n$text"

            WritingToolsTask.PROFESSIONAL ->
                "You are Apple Intelligence Writing Tools. Rewrite the following text in a polished, professional, and business-appropriate tone. Return ONLY the rewritten text with no preamble or quotes:\n\n$text"

            WritingToolsTask.CONCISE ->
                "You are Apple Intelligence Writing Tools. Rewrite the following text to be concise, direct, and succinct, removing filler words while keeping all important information. Return ONLY the rewritten text with no preamble or quotes:\n\n$text"

            WritingToolsTask.SUMMARY ->
                "You are Apple Intelligence Writing Tools. Provide a concise, clear summary of the following text. Return ONLY the summary:\n\n$text"

            WritingToolsTask.KEY_POINTS ->
                "You are Apple Intelligence Writing Tools. Extract the key takeaways and main points from the following text as bullet points (using •). Return ONLY the bullet points:\n\n$text"

            WritingToolsTask.LIST ->
                "You are Apple Intelligence Writing Tools. Format the following text into a clean, well-structured bulleted or numbered list. Return ONLY the list:\n\n$text"

            WritingToolsTask.TABLE ->
                "You are Apple Intelligence Writing Tools. Format the data and information in the following text into a clean markdown table. Return ONLY the table:\n\n$text"

            WritingToolsTask.COMPOSE ->
                "You are Apple Intelligence Writing Tools. Compose a well-written draft based on the following request: $instruction\n\nContext text:\n$text\n\nReturn ONLY the composed text:"

            WritingToolsTask.CUSTOM ->
                "You are Apple Intelligence Writing Tools. Apply the following change to the text:\nChange instruction: $instruction\n\nOriginal text:\n$text\n\nReturn ONLY the modified text with no preamble or quotes:"
        }
    }

    private fun cleanResponse(response: String): String {
        var cleaned = response.trim()
        if (cleaned.startsWith("```") && cleaned.endsWith("```")) {
            val lines = cleaned.lines()
            if (lines.size >= 2) {
                cleaned = lines.subList(1, lines.size - 1).joinToString("\n").trim()
            }
        }
        return cleaned
    }
}

enum class WritingToolsTask {
    PROOFREAD,
    REWRITE,
    FRIENDLY,
    PROFESSIONAL,
    CONCISE,
    SUMMARY,
    KEY_POINTS,
    LIST,
    TABLE,
    COMPOSE,
    CUSTOM
}
