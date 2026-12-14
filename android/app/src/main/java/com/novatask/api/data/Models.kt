package com.novatask.api.data

data class TaskStepDto(
    val id: String = "",
    val orderIndex: Int = 0,
    val title: String,
    val actionType: String = "note",
    val target: String = "",
    val status: String = "pending",
    val output: String = ""
)

data class TaskDto(
    val id: String,
    val title: String,
    val description: String = "",
    val status: String = "ready",
    val scheduleAt: String? = null,
    val repeatRule: String = "none",
    val sourcePrompt: String = "",
    val lastRunAt: String? = null,
    val steps: List<TaskStepDto> = emptyList()
)

data class PlanPreview(
    val title: String,
    val description: String,
    val repeatRule: String,
    val providerUsed: String,
    val steps: List<TaskStepDto>,
    val createdTask: TaskDto? = null
)

data class ScreenNode(
    val index: Int = 0,
    val role: String = "",
    val text: String = "",
    val desc: String = "",
    val id: String = "",
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val scrollable: Boolean = false,
    val editable: Boolean = false,
    val checked: Boolean = false,
    val depth: Int = 0,
    val cx: Int = 0,
    val cy: Int = 0
)

data class UiSnapshot(
    val packageName: String = "",
    val nodes: List<ScreenNode> = emptyList(),
    val treeText: String = ""
)

data class ReActTurn(
    val step: Int,
    val thought: String,
    val action: String,
    val nodeIndex: Int = -1,
    val target: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val text: String = "",
    val direction: String = "up",
    val observation: String = "",
    val done: Boolean = false,
    val summary: String = "",
    val providerUsed: String = ""
)

data class AppSettings(
    val directMode: Boolean = true,
    val backendUrl: String = "",
    val apiToken: String = "",
    val aiProvider: String = "gemini",
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-3.5-flash-lite",
    val geminiEnabled: Boolean = true,
    val groqApiKey: String = "",
    val groqModel: String = "llama-3.3-70b-versatile",
    val groqEnabled: Boolean = true,
    val openAiApiKey: String = "",
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val openAiModel: String = "gpt-4o-mini",
    val openAiEnabled: Boolean = true,
    val anthropicApiKey: String = "",
    val anthropicModel: String = "claude-3-5-sonnet-latest",
    val anthropicEnabled: Boolean = true,
    val customApiKey: String = "",
    val customBaseUrl: String = "",
    val customModel: String = "",
    val customEnabled: Boolean = false,
    val providerOrder: List<String> = listOf("gemini", "groq", "openai", "anthropic", "custom"),
    val sendScreenshots: Boolean = false,
    val directGeminiFallback: Boolean = true,
    val talkativeness: String = "every_step",
    val maxApiCallsPerTask: Int = 60,
    val maxTokensPerTask: Int = 120_000,
    val maxCostUsdPerTask: Double = 0.50
)
