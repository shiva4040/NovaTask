package com.novatask.api.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class NovaApiClient {

    private fun request(
        urlStr: String,
        method: String = "GET",
        body: JSONObject? = null,
        token: String = ""
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20000
            readTimeout = 60000
            setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) {
                setRequestProperty("X-API-Token", token)
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }
        return try {
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body.toString())
                    writer.flush()
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            } ?: ""
            code to text
        } finally {
            conn.disconnect()
        }
    }

    suspend fun healthCheck(settings: AppSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (settings.directMode || settings.backendUrl.isBlank()) {
                if (settings.aiProvider == "gemini") {
                    if (settings.geminiApiKey.isBlank()) error("Enter your Gemini API Key first.")
                    val raw = callGeminiJson(
                        settings.geminiApiKey,
                        settings.geminiModel,
                        "Return ONLY JSON: {\"ok\": true}",
                        null
                    )
                    if (raw.isNotBlank()) "Direct Gemini Ready • ${settings.geminiModel}" else error("Empty response")
                } else {
                    if (settings.openAiApiKey.isBlank()) error("Enter your API Key first.")
                    "Direct ${settings.aiProvider.uppercase()} Ready • ${settings.openAiModel}"
                }
            } else {
                val (code, text) = request("${settings.backendUrl}/api/health", token = settings.apiToken)
                if (code !in 200..299) error("HTTP $code: $text")
                val json = JSONObject(text)
                "Backend Connected • v${json.optString("version")} • provider=${json.optString("provider")}"
            }
        }
    }

    suspend fun listTasks(settings: AppSettings): Result<List<TaskDto>> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, text) = request("${settings.backendUrl}/api/tasks", token = settings.apiToken)
            if (code !in 200..299) error("HTTP $code: $text")
            val arr = JSONArray(text)
            (0 until arr.length()).map { parseTask(arr.getJSONObject(it)) }
        }
    }

    suspend fun planTask(
        settings: AppSettings,
        prompt: String,
        repeatRule: String = "none",
        createImmediately: Boolean = false
    ): Result<PlanPreview> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("prompt", prompt)
                put("repeat_rule", repeatRule)
                put("create_immediately", createImmediately)
                put("provider", settings.aiProvider)
                if (settings.aiProvider == "gemini" && settings.geminiApiKey.isNotBlank()) {
                    put("api_key", settings.geminiApiKey)
                    put("model", settings.geminiModel)
                } else if (settings.openAiApiKey.isNotBlank()) {
                    put("api_key", settings.openAiApiKey)
                    put("base_url", settings.openAiBaseUrl)
                    put("model", settings.openAiModel)
                }
            }
            if (settings.directMode || settings.backendUrl.isBlank()) {
                if (settings.aiProvider == "gemini" && settings.geminiApiKey.isNotBlank()) {
                    return@runCatching planDirectlyWithGemini(settings, prompt, repeatRule)
                }
                error("Add your Gemini API Key in the API tab (no server required).")
            }
            val backendResult = runCatching {
                val (code, text) = request("${settings.backendUrl}/api/tasks/plan", "POST", body, settings.apiToken)
                if (code !in 200..299) error("HTTP $code: $text")
                parsePlan(JSONObject(text))
            }
            if (backendResult.isSuccess) return@runCatching backendResult.getOrThrow()

            if (settings.directGeminiFallback && settings.geminiApiKey.isNotBlank()) {
                return@runCatching planDirectlyWithGemini(settings, prompt, repeatRule)
            }
            throw backendResult.exceptionOrNull() ?: IllegalStateException("Planning failed")
        }
    }

    suspend fun runTask(settings: AppSettings, taskId: String): Result<TaskDto> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, text) = request("${settings.backendUrl}/api/tasks/$taskId/run", "POST", null, settings.apiToken)
            if (code !in 200..299) error("HTTP $code: $text")
            parseTask(JSONObject(text))
        }
    }

    suspend fun deleteTask(settings: AppSettings, taskId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, text) = request("${settings.backendUrl}/api/tasks/$taskId", "DELETE", null, settings.apiToken)
            if (code !in 200..299) error("HTTP $code: $text")
        }
    }

    suspend fun nextReActStep(
        settings: AppSettings,
        goal: String,
        stepNumber: Int,
        maxSteps: Int,
        currentPackage: String,
        uiTree: String,
        nodes: List<ScreenNode>,
        history: List<ReActTurn>,
        screenshotBase64: String? = null,
        planText: String = ""
    ): Result<ReActTurn> = withContext(Dispatchers.IO) {
        runCatching {
            val nodesArr = JSONArray()
            nodes.take(80).forEach { n ->
                nodesArr.put(
                    JSONObject().apply {
                        put("index", n.index)
                        put("role", n.role)
                        put("text", n.text)
                        put("desc", n.desc)
                        put("id", n.id)
                        put("clickable", n.clickable)
                        put("longClickable", n.longClickable)
                        put("scrollable", n.scrollable)
                        put("editable", n.editable)
                        put("checked", n.checked)
                        put("cx", n.cx)
                        put("cy", n.cy)
                    }
                )
            }
            val histArr = JSONArray()
            history.takeLast(25).forEach { h ->
                histArr.put(
                    JSONObject().apply {
                        put("step", h.step)
                        put("thought", h.thought)
                        put("action", h.action)
                        put("target", h.target)
                        put("observation", h.observation)
                    }
                )
            }

            val body = JSONObject().apply {
                put("goal", goal)
                put("step_number", stepNumber)
                put("max_steps", maxSteps)
                put("current_package", currentPackage)
                put("ui_tree", uiTree.take(8000))
                put("screen_nodes", nodesArr)
                put("history", histArr)
                if (!screenshotBase64.isNullOrBlank()) {
                    put("screenshot_base64", screenshotBase64)
                }
                put("provider", settings.aiProvider)
                if (settings.aiProvider == "gemini" && settings.geminiApiKey.isNotBlank()) {
                    put("api_key", settings.geminiApiKey)
                    put("model", settings.geminiModel)
                } else if (settings.openAiApiKey.isNotBlank()) {
                    put("api_key", settings.openAiApiKey)
                    put("base_url", settings.openAiBaseUrl)
                    put("model", settings.openAiModel)
                }
            }

            if (settings.directMode || settings.backendUrl.isBlank()) {
                if (settings.aiProvider == "gemini" && settings.geminiApiKey.isNotBlank()) {
                    return@runCatching reActDirectlyWithGemini(
                        settings, goal, stepNumber, currentPackage, uiTree, nodesArr, histArr, screenshotBase64, planText
                    )
                }
                if (settings.aiProvider == "anthropic" && settings.openAiApiKey.isNotBlank()) {
                    return@runCatching reActDirectlyWithAnthropic(
                        settings, goal, stepNumber, currentPackage, uiTree, histArr, screenshotBase64, planText
                    )
                }
                if (settings.aiProvider != "gemini" && settings.openAiApiKey.isNotBlank()) {
                    return@runCatching reActDirectlyWithOpenAiCompatible(
                        settings, goal, stepNumber, currentPackage, uiTree, histArr, screenshotBase64, planText
                    )
                }
                error("Add your API Key in Settings to run NovaTask directly on your phone.")
            }
            val backendRes = runCatching {
                val (code, text) = request("${settings.backendUrl}/api/agent/step", "POST", body, settings.apiToken)
                if (code !in 200..299) error("HTTP $code: $text")
                parseReActTurn(stepNumber, JSONObject(text))
            }
            if (backendRes.isSuccess) return@runCatching backendRes.getOrThrow()

            if (settings.directGeminiFallback && settings.geminiApiKey.isNotBlank()) {
                return@runCatching reActDirectlyWithGemini(
                    settings, goal, stepNumber, currentPackage, uiTree, nodesArr, histArr, screenshotBase64, planText
                )
            }
            throw backendRes.exceptionOrNull() ?: IllegalStateException("ReAct API call failed")
        }
    }

    private fun planDirectlyWithGemini(
        settings: AppSettings,
        prompt: String,
        repeatRule: String
    ): PlanPreview {
        val sys = """Return ONLY valid JSON:
{"title":"short title","description":"summary","repeat_rule":"none|hourly|daily|weekly","steps":[{"order_index":0,"title":"step","action_type":"open_app|tap_hint|input_text|wait|notify|http_request|note","target":"target"}]}
Request: $prompt"""
        val raw = callGeminiJson(settings.geminiApiKey, settings.geminiModel, sys, null)
        val obj = extractJsonObject(raw)
        val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until stepsArr.length()).map { i ->
            val s = stepsArr.getJSONObject(i)
            TaskStepDto(
                orderIndex = s.optInt("order_index", i),
                title = s.optString("title", "Step ${i + 1}"),
                actionType = s.optString("action_type", "note"),
                target = s.optString("target", "")
            )
        }
        return PlanPreview(
            title = obj.optString("title", prompt.take(48)),
            description = obj.optString("description", ""),
            repeatRule = obj.optString("repeat_rule", repeatRule),
            providerUsed = "direct-gemini:${settings.geminiModel}",
            steps = steps
        )
    }

    suspend fun generateSubGoalPlan(settings: AppSettings, goal: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val planPrompt = """Break this Android user goal into a short numbered sub-goal checklist (max 6 phases). If it is a simple single-question chat or 1-step command, return {"plan":""}.
Return ONLY JSON: {"plan":"1. ... 2. ..."}
Goal: $goal"""
            val raw = callConfiguredAiText(settings, planPrompt)
            extractJsonObject(raw).optString("plan", "").trim()
        }.getOrDefault("")
    }

    private fun callConfiguredAiText(settings: AppSettings, prompt: String): String {
        return when {
            settings.aiProvider == "gemini" && settings.geminiApiKey.isNotBlank() ->
                callGeminiJson(settings.geminiApiKey, settings.geminiModel, prompt, null)
            settings.aiProvider == "anthropic" && settings.openAiApiKey.isNotBlank() -> {
                val url = URL("${settings.openAiBaseUrl.trimEnd('/')}/messages")
                val payload = JSONObject()
                    .put("model", settings.openAiModel)
                    .put("max_tokens", 1024)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 15000; readTimeout = 30000; doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-api-key", settings.openAiApiKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                val resp = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                conn.disconnect()
                JSONObject(resp).getJSONArray("content").getJSONObject(0).optString("text", "{}")
            }
            settings.openAiApiKey.isNotBlank() -> {
                val url = URL("${settings.openAiBaseUrl.trimEnd('/')}/chat/completions")
                val payload = JSONObject()
                    .put("model", settings.openAiModel)
                    .put("temperature", 0.1)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 15000; readTimeout = 30000; doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${settings.openAiApiKey}")
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                val resp = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                conn.disconnect()
                JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "{}")
            }
            else -> "{}"
        }
    }

    private fun buildReActPrompt(
        goal: String,
        stepNumber: Int,
        currentPackage: String,
        uiTree: String,
        histArr: JSONArray,
        planText: String = ""
    ): String {
        val planSection = if (planText.isNotBlank()) "\nSubGoalPlan: $planText" else ""
        return """You are NovaTask, an advanced autonomous Android agent & helpful assistant.
Rules:
1. Only set "action":"done", "done":true on Step 1 if the user's request is purely a conversational question that needs ZERO phone/app interaction.
2. To open ANY app, ALWAYS go "home", then "swipe" direction "up" to open the App Drawer, and "tap" the app icon (swipe left/right/up if needed to find it). NEVER use "open_app" or guess package names — always navigate via Home and App Drawer like a human.
3. NEVER set "done":true prematurely after only opening an app, navigating, or searching! For multi-part or counted goals (e.g. "Find 5 posts over 10,000 likes and create a new collection"), track exact progress in "thought" (e.g. "[2/5 saved] Checking next post likes") and complete EVERY sub-goal and Save/Confirm button before setting "done":true.
4. NEVER repeat an action from History that already failed or left the screen unchanged — pick an alternative node, scroll, or back.
5. Keep "thought" concise with current progress. When truly finished, set "done":true and write a clear, accurate "summary" based ONLY on what is visibly confirmed on the final screen (matching the user's language).
Return ONLY valid JSON:
{"thought":"...","action":"tap|long_press|input_text|swipe|open_app|open_url|open_settings|back|home|recents|notifications|quick_settings|wait|notify|done","node_index":-1,"target":"...","x":0,"y":0,"text":"...","direction":"up|down|left|right","done":false,"summary":"..."}
Goal: $goal$planSection
Package: $currentPackage
Step: $stepNumber
History: $histArr
UI_Tree:
${uiTree.take(8000)}"""
    }

    private fun reActDirectlyWithGemini(
        settings: AppSettings,
        goal: String,
        stepNumber: Int,
        currentPackage: String,
        uiTree: String,
        nodesArr: JSONArray,
        histArr: JSONArray,
        screenshotBase64: String?,
        planText: String = ""
    ): ReActTurn {
        val prompt = buildReActPrompt(goal, stepNumber, currentPackage, uiTree, histArr, planText)
        val raw = callGeminiJson(settings.geminiApiKey, settings.geminiModel, prompt, screenshotBase64)
        val obj = extractJsonObject(raw)
        return parseReActTurn(stepNumber, obj, "direct-gemini:${settings.geminiModel}")
    }

    private fun reActDirectlyWithOpenAiCompatible(
        settings: AppSettings,
        goal: String,
        stepNumber: Int,
        currentPackage: String,
        uiTree: String,
        histArr: JSONArray,
        screenshotBase64: String?,
        planText: String = ""
    ): ReActTurn {
        val prompt = buildReActPrompt(goal, stepNumber, currentPackage, uiTree, histArr, planText)
        val base = settings.openAiBaseUrl.trimEnd('/')
        val url = URL("$base/chat/completions")
        val contentArr = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        if (!screenshotBase64.isNullOrBlank() && settings.aiProvider != "groq") {
            contentArr.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$screenshotBase64"))
            )
        }
        val payload = JSONObject()
            .put("model", settings.openAiModel)
            .put("temperature", 0.1)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArr)))
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 45000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${settings.openAiApiKey}")
        }
        OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().readText()
        conn.disconnect()
        if (code !in 200..299) error("${settings.aiProvider.uppercase()} HTTP $code: ${text.take(220)}")
        val content = JSONObject(text)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .optString("content", "{}")
        return parseReActTurn(stepNumber, extractJsonObject(content), "direct-${settings.aiProvider}:${settings.openAiModel}")
    }

    private fun reActDirectlyWithAnthropic(
        settings: AppSettings,
        goal: String,
        stepNumber: Int,
        currentPackage: String,
        uiTree: String,
        histArr: JSONArray,
        screenshotBase64: String?,
        planText: String = ""
    ): ReActTurn {
        val prompt = buildReActPrompt(goal, stepNumber, currentPackage, uiTree, histArr, planText)
        val contentArr = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        if (!screenshotBase64.isNullOrBlank()) {
            contentArr.put(
                JSONObject()
                    .put("type", "image")
                    .put(
                        "source",
                        JSONObject()
                            .put("type", "base64")
                            .put("media_type", "image/jpeg")
                            .put("data", screenshotBase64)
                    )
            )
        }
        val payload = JSONObject()
            .put("model", settings.openAiModel)
            .put("max_tokens", 1024)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArr)))
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 45000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-api-key", settings.openAiApiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().readText()
        conn.disconnect()
        if (code !in 200..299) error("Anthropic HTTP $code: ${text.take(220)}")
        val content = JSONObject(text)
            .getJSONArray("content")
            .getJSONObject(0)
            .optString("text", "{}")
        return parseReActTurn(stepNumber, extractJsonObject(content), "direct-anthropic:${settings.openAiModel}")
    }

    private fun callGeminiJson(
        apiKey: String,
        model: String,
        prompt: String,
        screenshotBase64: String?
    ): String {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (!screenshotBase64.isNullOrBlank()) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", screenshotBase64)
                )
            )
        }
        val genConfig = JSONObject()
            .put("temperature", 0.1)
            .put("responseMimeType", "application/json")
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            put("generationConfig", genConfig)
        }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        var lastError: Exception? = null
        for (attempt in 0..2) {
            try {
                val (code, text) = request(url, "POST", payload)
                if (code in 200..299) {
                    return JSONObject(text)
                        .getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                }
                if (code in listOf(429, 500, 502, 503, 504) && attempt < 2) {
                    Thread.sleep(1500L * (attempt + 1))
                    continue
                }
                error("Gemini HTTP $code: ${text.take(220)}")
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) {
                    Thread.sleep(1500L * (attempt + 1))
                    continue
                }
            }
        }
        throw lastError ?: IllegalStateException("Gemini API request failed")
    }

    private fun extractJsonObject(text: String): JSONObject {
        val trimmed = text.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        val json = if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
        return JSONObject(json)
    }

    private fun parsePlan(obj: JSONObject): PlanPreview {
        val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until stepsArr.length()).map { i ->
            val s = stepsArr.getJSONObject(i)
            TaskStepDto(
                orderIndex = s.optInt("order_index", i),
                title = s.optString("title", "Step ${i + 1}"),
                actionType = s.optString("action_type", "note"),
                target = s.optString("target", "")
            )
        }
        val created = obj.optJSONObject("created_task")?.let { parseTask(it) }
        return PlanPreview(
            title = obj.optString("title", "Untitled task"),
            description = obj.optString("description", ""),
            repeatRule = obj.optString("repeat_rule", "none"),
            providerUsed = obj.optString("provider_used", "api"),
            steps = steps,
            createdTask = created
        )
    }

    private fun parseTask(obj: JSONObject): TaskDto {
        val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until stepsArr.length()).map { i ->
            val s = stepsArr.getJSONObject(i)
            TaskStepDto(
                id = s.optString("id"),
                orderIndex = s.optInt("order_index", i),
                title = s.optString("title"),
                actionType = s.optString("action_type", "note"),
                target = s.optString("target", ""),
                status = s.optString("status", "pending"),
                output = s.optString("output", "")
            )
        }
        return TaskDto(
            id = obj.optString("id"),
            title = obj.optString("title"),
            description = obj.optString("description", ""),
            status = obj.optString("status", "ready"),
            scheduleAt = if (obj.isNull("schedule_at")) null else obj.optString("schedule_at"),
            repeatRule = obj.optString("repeat_rule", "none"),
            sourcePrompt = obj.optString("source_prompt", ""),
            lastRunAt = if (obj.isNull("last_run_at")) null else obj.optString("last_run_at"),
            steps = steps
        )
    }

    private fun parseReActTurn(
        stepNumber: Int,
        obj: JSONObject,
        defaultProvider: String = "api"
    ): ReActTurn = ReActTurn(
        step = stepNumber,
        thought = obj.optString("thought", ""),
        action = obj.optString("action", "wait"),
        nodeIndex = obj.optInt("node_index", -1),
        target = obj.optString("target", ""),
        x = obj.optInt("x", 0),
        y = obj.optInt("y", 0),
        text = obj.optString("text", ""),
        direction = obj.optString("direction", "up"),
        done = obj.optBoolean("done", false),
        summary = obj.optString("summary", ""),
        providerUsed = obj.optString("provider_used", defaultProvider)
    )

    data class VerifiedWorkflowResult(
        val valid: Boolean,
        val reason: String,
        val summary: String,
        val refinedSteps: List<ReActTurn>
    )

    suspend fun verifyAndRefineWorkflowWithAi(
        settings: AppSettings,
        goal: String,
        steps: List<ReActTurn>,
        summary: String
    ): Result<VerifiedWorkflowResult> = withContext(Dispatchers.IO) {
        runCatching {
            val stepsJson = JSONArray()
            steps.forEach { s ->
                stepsJson.put(
                    JSONObject().apply {
                        put("step", s.step)
                        put("action", s.action)
                        put("target", s.target)
                        put("text", s.text)
                        put("direction", s.direction)
                        put("thought", s.thought)
                        put("observation", s.observation)
                        put("done", s.done)
                    }
                )
            }
            val verifyPrompt = """You are NovaTask Workflow Auditor.
Verify whether the recorded steps genuinely and accurately accomplished the user's Goal, and refine them into a clean, minimal, accurate replayable workflow.
Rules:
1. Set "valid": true ONLY if the steps actually completed the Goal (not random, failed, aborted, or claiming app missing without checking).
2. Remove any failed, duplicate, or noisy steps in "refined_steps" and edit/clean step descriptions so every step is clear and accurate.
3. Return ONLY valid JSON:
{"valid":true,"reason":"...","summary":"...","refined_steps":[{"action":"...","target":"...","text":"...","direction":"up","thought":"...","done":false}]}
Goal: $goal
FinalSummary: $summary
RecordedSteps: $stepsJson"""

            val raw = when {
                settings.aiProvider == "gemini" && settings.geminiApiKey.isNotBlank() ->
                    callGeminiJson(settings.geminiApiKey, settings.geminiModel, verifyPrompt, null)
                settings.aiProvider == "anthropic" && settings.openAiApiKey.isNotBlank() -> {
                    val url = URL("${settings.openAiBaseUrl.trimEnd('/')}/messages")
                    val payload = JSONObject()
                        .put("model", settings.openAiModel)
                        .put("max_tokens", 1024)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", verifyPrompt)))
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; connectTimeout = 15000; readTimeout = 30000; doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("x-api-key", settings.openAiApiKey)
                        setRequestProperty("anthropic-version", "2023-06-01")
                    }
                    OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                    val resp = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                    conn.disconnect()
                    JSONObject(resp).getJSONArray("content").getJSONObject(0).optString("text", "{}")
                }
                settings.openAiApiKey.isNotBlank() -> {
                    val url = URL("${settings.openAiBaseUrl.trimEnd('/')}/chat/completions")
                    val payload = JSONObject()
                        .put("model", settings.openAiModel)
                        .put("temperature", 0.1)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", verifyPrompt)))
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; connectTimeout = 15000; readTimeout = 30000; doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Authorization", "Bearer ${settings.openAiApiKey}")
                    }
                    OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                    val resp = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                    conn.disconnect()
                    JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "{}")
                }
                else -> error("No API key configured for workflow verification")
            }

            val obj = extractJsonObject(raw)
            val valid = obj.optBoolean("valid", false)
            val reason = obj.optString("reason", "")
            val cleanSummary = obj.optString("summary", summary).ifBlank { summary }
            val refinedArr = obj.optJSONArray("refined_steps") ?: JSONArray()
            val refined = (0 until refinedArr.length()).map { idx ->
                val s = refinedArr.getJSONObject(idx)
                ReActTurn(
                    step = idx + 1,
                    thought = s.optString("thought", ""),
                    action = s.optString("action", "tap"),
                    target = s.optString("target", ""),
                    text = s.optString("text", ""),
                    direction = s.optString("direction", "up"),
                    done = s.optBoolean("done", idx == refinedArr.length() - 1),
                    summary = if (idx == refinedArr.length() - 1) cleanSummary else ""
                )
            }
            VerifiedWorkflowResult(
                valid = valid,
                reason = reason,
                summary = cleanSummary,
                refinedSteps = refined
            )
        }
    }
}
