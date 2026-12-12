package com.novatask.api.data

import android.content.Context

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("novatask_api_prefs", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        directMode = prefs.getBoolean("direct_mode", true),
        backendUrl = prefs.getString("backend_url", "") ?: "",
        apiToken = prefs.getString("api_token", "") ?: "",
        aiProvider = prefs.getString("ai_provider", "gemini") ?: "gemini",
        geminiApiKey = prefs.getString("gemini_api_key", "") ?: "",
        geminiModel = prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite",
        openAiApiKey = prefs.getString("openai_api_key", "") ?: "",
        openAiBaseUrl = prefs.getString("openai_base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1",
        openAiModel = prefs.getString("openai_model", "gpt-4o-mini") ?: "gpt-4o-mini",
        sendScreenshots = prefs.getBoolean("send_screenshots", false),
        directGeminiFallback = prefs.getBoolean("direct_gemini_fallback", true)
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putBoolean("direct_mode", settings.directMode)
            .putString("backend_url", settings.backendUrl.trim().trimEnd('/'))
            .putString("api_token", settings.apiToken.trim())
            .putString("ai_provider", settings.aiProvider.trim().lowercase())
            .putString("gemini_api_key", settings.geminiApiKey.trim())
            .putString("gemini_model", settings.geminiModel.trim().ifEmpty { "gemini-3.5-flash-lite" })
            .putString("openai_api_key", settings.openAiApiKey.trim())
            .putString("openai_base_url", settings.openAiBaseUrl.trim().trimEnd('/'))
            .putString("openai_model", settings.openAiModel.trim().ifEmpty { "gpt-4o-mini" })
            .putBoolean("send_screenshots", settings.sendScreenshots)
            .putBoolean("direct_gemini_fallback", settings.directGeminiFallback)
            .apply()
    }
}
