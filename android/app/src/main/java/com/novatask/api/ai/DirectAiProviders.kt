package com.novatask.api.ai

import com.novatask.api.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

/**
 * Cancellable HTTP provider implementations for Gemini, Groq, OpenAI, Anthropic, Custom, and Offline rules.
 */
class GeminiProviderClient(
    private val apiKey: String,
    override val modelName: String,
    private val enabled: Boolean
) : AiProviderClient {
    override val id = "gemini"
    override val supportsVision = true
    override val isOfflineCapable = false
    private val activeConn = AtomicReference<HttpURLConnection?>(null)

    override fun isConfigured(): Boolean = enabled && apiKey.isNotBlank()

    override fun cancelPending() {
        activeConn.getAndSet(null)?.let { runCatching { it.disconnect() } }
    }

    override suspend fun complete(prompt: String, screenshotBase64: String?, maxTokens: Int): AiCompletionResult {
        val start = System.currentTimeMillis()
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (!screenshotBase64.isNullOrBlank()) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", screenshotBase64)
                )
            )
        }
        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.1)
                    .put("maxOutputTokens", maxTokens)
                    .put("responseMimeType", "application/json")
            )
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 40000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        activeConn.set(conn)
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
            if (code !in 200..299) error("Gemini HTTP $code: ${text.take(200)}")
            val root = JSONObject(text)
            val reply = root.getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
            val usage = root.optJSONObject("usageMetadata")
            val inTok = usage?.optInt("promptTokenCount", 0) ?: 0
            val outTok = usage?.optInt("candidatesTokenCount", 0) ?: 0
            val estCost = (inTok * 0.0000001) + (outTok * 0.0000004)
            AiCompletionResult(reply, id, modelName, inTok, outTok, System.currentTimeMillis() - start, estCost)
        } finally {
            activeConn.compareAndSet(conn, null)
            runCatching { conn.disconnect() }
        }
    }
}

class OpenAiCompatibleProviderClient(
    override val id: String,
    private val baseUrl: String,
    private val apiKey: String,
    override val modelName: String,
    override val supportsVision: Boolean,
    private val enabled: Boolean
) : AiProviderClient {
    override val isOfflineCapable = false
    private val activeConn = AtomicReference<HttpURLConnection?>(null)

    override fun isConfigured(): Boolean = enabled && apiKey.isNotBlank() && baseUrl.isNotBlank() && modelName.isNotBlank()

    override fun cancelPending() {
        activeConn.getAndSet(null)?.let { runCatching { it.disconnect() } }
    }

    override suspend fun complete(prompt: String, screenshotBase64: String?, maxTokens: Int): AiCompletionResult {
        val start = System.currentTimeMillis()
        val contentArr = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        if (supportsVision && !screenshotBase64.isNullOrBlank()) {
            contentArr.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$screenshotBase64"))
            )
        }
        val payload = JSONObject()
            .put("model", modelName)
            .put("temperature", 0.1)
            .put("max_tokens", maxTokens)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArr)))
        val conn = (URL("${baseUrl.trimEnd('/')}/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 40000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        activeConn.set(conn)
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
            if (code !in 200..299) error("$id HTTP $code: ${text.take(200)}")
            val root = JSONObject(text)
            val reply = root.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content", "{}")
            val usage = root.optJSONObject("usage")
            val inTok = usage?.optInt("prompt_tokens", 0) ?: 0
            val outTok = usage?.optInt("completion_tokens", 0) ?: 0
            val estCost = (inTok * 0.0000003) + (outTok * 0.0000009)
            AiCompletionResult(reply, id, modelName, inTok, outTok, System.currentTimeMillis() - start, estCost)
        } finally {
            activeConn.compareAndSet(conn, null)
            runCatching { conn.disconnect() }
        }
    }
}

class AnthropicProviderClient(
    private val apiKey: String,
    override val modelName: String,
    private val enabled: Boolean
) : AiProviderClient {
    override val id = "anthropic"
    override val supportsVision = true
    override val isOfflineCapable = false
    private val activeConn = AtomicReference<HttpURLConnection?>(null)

    override fun isConfigured(): Boolean =
        enabled && apiKey.isNotBlank() && !apiKey.startsWith("sk-ant-usr-") && modelName.isNotBlank()

    override fun cancelPending() {
        activeConn.getAndSet(null)?.let { runCatching { it.disconnect() } }
    }

    override suspend fun complete(prompt: String, screenshotBase64: String?, maxTokens: Int): AiCompletionResult {
        val start = System.currentTimeMillis()
        val contentArr = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        if (!screenshotBase64.isNullOrBlank()) {
            contentArr.put(
                JSONObject()
                    .put("type", "image")
                    .put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", screenshotBase64))
            )
        }
        val payload = JSONObject()
            .put("model", modelName)
            .put("max_tokens", maxTokens)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArr)))
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 40000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        activeConn.set(conn)
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
            if (code !in 200..299) error("Anthropic HTTP $code: ${text.take(200)}")
            val root = JSONObject(text)
            val reply = root.getJSONArray("content").getJSONObject(0).optString("text", "{}")
            val usage = root.optJSONObject("usage")
            val inTok = usage?.optInt("input_tokens", 0) ?: 0
            val outTok = usage?.optInt("output_tokens", 0) ?: 0
            val estCost = (inTok * 0.000003) + (outTok * 0.000015)
            AiCompletionResult(reply, id, modelName, inTok, outTok, System.currentTimeMillis() - start, estCost)
        } finally {
            activeConn.compareAndSet(conn, null)
            runCatching { conn.disconnect() }
        }
    }
}

class OfflineRuleProviderClient : AiProviderClient {
    override val id = "offline"
    override val modelName = "on-device-rules"
    override val supportsVision = false
    override val isOfflineCapable = true
    override fun isConfigured(): Boolean = true

    override suspend fun complete(prompt: String, screenshotBase64: String?, maxTokens: Int): AiCompletionResult {
        val lower = prompt.lowercase()
        val actionJson = when {
            lower.contains("go home") || lower.contains("home screen") ->
                """{"thought":"Offline home command","action":"home","done":true,"summary":"Went to Home screen (offline mode)."}"""
            lower.contains("go back") || lower.contains("back") ->
                """{"thought":"Offline back command","action":"back","done":true,"summary":"Navigated back (offline mode)."}"""
            lower.contains("wifi") || lower.contains("settings") ->
                """{"thought":"Offline settings command","action":"open_settings","target":"wifi","done":true,"summary":"Opened settings (offline mode)."}"""
            else ->
                """{"thought":"Offline mode active","action":"done","done":true,"summary":"Offline mode: only basic device navigation (home, back, settings) is available without internet."}"""
        }
        return AiCompletionResult(actionJson, id, modelName, 0, 0, 1, 0.0)
    }
}

fun buildRouterFromSettings(settings: AppSettings, isNetworkAvailable: () -> Boolean): ModelRouter {
    val list = listOf(
        GeminiProviderClient(settings.geminiApiKey, settings.geminiModel, settings.geminiEnabled),
        OpenAiCompatibleProviderClient("groq", "https://api.groq.com/openai/v1", settings.groqApiKey, settings.groqModel, supportsVision = false, enabled = settings.groqEnabled),
        OpenAiCompatibleProviderClient("openai", settings.openAiBaseUrl, settings.openAiApiKey, settings.openAiModel, supportsVision = true, enabled = settings.openAiEnabled),
        AnthropicProviderClient(settings.anthropicApiKey, settings.anthropicModel, settings.anthropicEnabled),
        OpenAiCompatibleProviderClient("custom", settings.customBaseUrl, settings.customApiKey, settings.customModel, supportsVision = true, enabled = settings.customEnabled),
        OfflineRuleProviderClient()
    )
    return ModelRouter(
        providers = list,
        providerOrder = settings.providerOrder,
        costTracker = TaskCostTracker(
            maxCalls = settings.maxApiCallsPerTask,
            maxTokens = settings.maxTokensPerTask,
            maxCostUsd = settings.maxCostUsdPerTask
        ),
        isNetworkAvailable = isNetworkAvailable
    )
}
