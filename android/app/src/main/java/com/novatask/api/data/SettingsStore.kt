package com.novatask.api.data

import android.content.Context
import android.content.SharedPreferences
import com.novatask.api.BuildConfig

/**
 * Persists app settings and API keys in private app SharedPreferences.
 * Optional local-only build seeds (from gitignored local.properties) populate empty keys on first run.
 */
class SettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private var prefs: SharedPreferences = createStandardPrefs(appContext)

    private fun createStandardPrefs(context: Context): SharedPreferences {
        runCatching { context.deleteSharedPreferences("novatask_secure_prefs") }
        return context.getSharedPreferences("novatask_api_prefs", Context.MODE_PRIVATE)
    }

    private fun resetToFallbackPrefs() {
        runCatching {
            appContext.deleteSharedPreferences("novatask_secure_prefs")
            appContext.deleteSharedPreferences("novatask_api_prefs")
        }
        prefs = appContext.getSharedPreferences("novatask_api_prefs", Context.MODE_PRIVATE)
    }

    private fun keyOrSeed(prefKey: String, seed: String): String {
        val stored = prefs.getString(prefKey, "")?.trim().orEmpty()
        if (stored.isNotEmpty()) return stored
        return seed.trim()
    }

    fun load(): AppSettings {
        return try {
            loadInternal()
        } catch (_: Throwable) {
            resetToFallbackPrefs()
            runCatching { loadInternal() }.getOrDefault(AppSettings())
        }
    }

    private fun loadInternal(): AppSettings {
        val orderRaw = prefs.getString("provider_order", "gemini").orEmpty()
        val order = orderRaw.split(",").map { it.trim().lowercase() }.filter { it == "gemini" }
            .ifEmpty { listOf("gemini") }

        return AppSettings(
            directMode = prefs.getBoolean("direct_mode", true),
            backendUrl = prefs.getString("backend_url", "") ?: "",
            apiToken = prefs.getString("api_token", "") ?: "",
            aiProvider = "gemini",
            geminiApiKey = keyOrSeed("gemini_api_key", BuildConfig.SEED_GEMINI_KEY),
            geminiModel = (prefs.getString("gemini_model", "gemini-flash-latest") ?: "gemini-flash-latest")
                .let { if (it == "gemini-2.5-flash" || it == "gemini-3.5-flash-lite") "gemini-flash-latest" else it },
            geminiEnabled = true,
            groqApiKey = "",
            groqModel = "openai/gpt-oss-20b",
            groqEnabled = false,
            openAiApiKey = "",
            openAiBaseUrl = "https://api.openai.com/v1",
            openAiModel = "gpt-4o-mini",
            openAiEnabled = false,
            anthropicApiKey = "",
            anthropicModel = "claude-sonnet-4-20250514",
            anthropicEnabled = false,
            customApiKey = "",
            customBaseUrl = "",
            customModel = "",
            customEnabled = false,
            providerOrder = order,
            sendScreenshots = prefs.getBoolean("send_screenshots", false),
            directGeminiFallback = prefs.getBoolean("direct_gemini_fallback", true),
            talkativeness = prefs.getString("talkativeness", "every_step") ?: "every_step",
            maxApiCallsPerTask = prefs.getInt("max_api_calls", 60),
            maxTokensPerTask = prefs.getInt("max_tokens_per_task", 120_000),
            maxCostUsdPerTask = prefs.getFloat("max_cost_usd", 0.50f).toDouble()
        )
    }

    fun save(settings: AppSettings) {
        try {
            saveInternal(settings)
        } catch (_: Throwable) {
            resetToFallbackPrefs()
            runCatching { saveInternal(settings) }
        }
    }

    private fun saveInternal(settings: AppSettings) {
        prefs.edit()
            .putBoolean("direct_mode", settings.directMode)
            .putString("backend_url", settings.backendUrl.trim().trimEnd('/'))
            .putString("api_token", settings.apiToken.trim())
            .putString("ai_provider", settings.aiProvider.trim().lowercase())
            .putString("gemini_api_key", settings.geminiApiKey.trim())
            .putString("gemini_model", settings.geminiModel.trim().ifEmpty { "gemini-flash-latest" })
            .putBoolean("gemini_enabled", settings.geminiEnabled)
            .putString("groq_api_key", settings.groqApiKey.trim())
            .putString("groq_model", settings.groqModel.trim().ifEmpty { "openai/gpt-oss-20b" })
            .putBoolean("groq_enabled", settings.groqEnabled)
            .putString("openai_api_key", settings.openAiApiKey.trim())
            .putString("openai_base_url", settings.openAiBaseUrl.trim().trimEnd('/'))
            .putString("openai_model", settings.openAiModel.trim().ifEmpty { "gpt-4o-mini" })
            .putBoolean("openAi_enabled", settings.openAiEnabled)
            .putBoolean("openai_enabled", settings.openAiEnabled)
            .putString("anthropic_api_key", settings.anthropicApiKey.trim())
            .putString("anthropic_model", settings.anthropicModel.trim().ifEmpty { "claude-sonnet-4-20250514" })
            .putBoolean("anthropic_enabled", settings.anthropicEnabled)
            .putString("custom_api_key", settings.customApiKey.trim())
            .putString("custom_base_url", settings.customBaseUrl.trim().trimEnd('/'))
            .putString("custom_model", settings.customModel.trim())
            .putBoolean("custom_enabled", settings.customEnabled)
            .putString("provider_order", settings.providerOrder.joinToString(","))
            .putBoolean("send_screenshots", settings.sendScreenshots)
            .putBoolean("direct_gemini_fallback", settings.directGeminiFallback)
            .putString("talkativeness", settings.talkativeness)
            .putInt("max_api_calls", settings.maxApiCallsPerTask)
            .putInt("max_tokens_per_task", settings.maxTokensPerTask)
            .putFloat("max_cost_usd", settings.maxCostUsdPerTask.toFloat())
            .apply()
    }
}
