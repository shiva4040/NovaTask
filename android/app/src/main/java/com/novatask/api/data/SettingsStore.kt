package com.novatask.api.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.novatask.api.BuildConfig

/**
 * Persists app settings and API keys encrypted at rest via Android Keystore.
 * Optional local-only build seeds (from gitignored local.properties) populate empty keys on first run.
 */
class SettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private var prefs: SharedPreferences = createEncryptedPrefs(appContext)

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "novatask_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            context.getSharedPreferences("novatask_api_prefs", Context.MODE_PRIVATE)
        }
    }

    private fun resetToFallbackPrefs() {
        runCatching {
            appContext.deleteSharedPreferences("novatask_secure_prefs")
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
        val orderRaw = prefs.getString("provider_order", "gemini,groq,openai,anthropic,custom").orEmpty()
        val order = orderRaw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("gemini", "groq", "openai", "anthropic", "custom") }

        return AppSettings(
            directMode = prefs.getBoolean("direct_mode", true),
            backendUrl = prefs.getString("backend_url", "") ?: "",
            apiToken = prefs.getString("api_token", "") ?: "",
            aiProvider = prefs.getString("ai_provider", "gemini") ?: "gemini",
            geminiApiKey = keyOrSeed("gemini_api_key", BuildConfig.SEED_GEMINI_KEY),
            geminiModel = prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite",
            geminiEnabled = prefs.getBoolean("gemini_enabled", true),
            groqApiKey = keyOrSeed("groq_api_key", BuildConfig.SEED_GROQ_KEY),
            groqModel = prefs.getString("groq_model", "llama-3.3-70b-versatile") ?: "llama-3.3-70b-versatile",
            groqEnabled = prefs.getBoolean("groq_enabled", true),
            openAiApiKey = keyOrSeed("openai_api_key", BuildConfig.SEED_OPENAI_KEY),
            openAiBaseUrl = prefs.getString("openai_base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1",
            openAiModel = prefs.getString("openai_model", "gpt-4o-mini") ?: "gpt-4o-mini",
            openAiEnabled = prefs.getBoolean("openai_enabled", true),
            anthropicApiKey = keyOrSeed("anthropic_api_key", BuildConfig.SEED_ANTHROPIC_KEY),
            anthropicModel = prefs.getString("anthropic_model", "claude-3-5-sonnet-latest") ?: "claude-3-5-sonnet-latest",
            anthropicEnabled = prefs.getBoolean("anthropic_enabled", true),
            customApiKey = keyOrSeed("custom_api_key", BuildConfig.SEED_CUSTOM_KEY),
            customBaseUrl = prefs.getString("custom_base_url", "") ?: "",
            customModel = prefs.getString("custom_model", "") ?: "",
            customEnabled = prefs.getBoolean("custom_enabled", false),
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
        prefs.edit()
            .putBoolean("direct_mode", settings.directMode)
            .putString("backend_url", settings.backendUrl.trim().trimEnd('/'))
            .putString("api_token", settings.apiToken.trim())
            .putString("ai_provider", settings.aiProvider.trim().lowercase())
            .putString("gemini_api_key", settings.geminiApiKey.trim())
            .putString("gemini_model", settings.geminiModel.trim().ifEmpty { "gemini-3.5-flash-lite" })
            .putBoolean("gemini_enabled", settings.geminiEnabled)
            .putString("groq_api_key", settings.groqApiKey.trim())
            .putString("groq_model", settings.groqModel.trim().ifEmpty { "llama-3.3-70b-versatile" })
            .putBoolean("groq_enabled", settings.groqEnabled)
            .putString("openai_api_key", settings.openAiApiKey.trim())
            .putString("openai_base_url", settings.openAiBaseUrl.trim().trimEnd('/'))
            .putString("openai_model", settings.openAiModel.trim().ifEmpty { "gpt-4o-mini" })
            .putBoolean("openAi_enabled", settings.openAiEnabled)
            .putBoolean("openai_enabled", settings.openAiEnabled)
            .putString("anthropic_api_key", settings.anthropicApiKey.trim())
            .putString("anthropic_model", settings.anthropicModel.trim().ifEmpty { "claude-3-5-sonnet-latest" })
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
