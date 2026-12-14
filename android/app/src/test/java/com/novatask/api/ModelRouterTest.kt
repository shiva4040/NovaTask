package com.novatask.api.ai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeProvider(
    override val id: String,
    override val modelName: String,
    override val supportsVision: Boolean = true,
    override val isOfflineCapable: Boolean = false,
    private val configured: Boolean = true,
    private val handler: suspend (String, String?) -> AiCompletionResult
) : AiProviderClient {
    var calls = 0
    override fun isConfigured(): Boolean = configured
    override suspend fun complete(prompt: String, screenshotBase64: String?, maxTokens: Int): AiCompletionResult {
        calls++
        return handler(prompt, screenshotBase64)
    }
}

class ModelRouterTest {

    @Test
    fun `difficulty classifier distinguishes simple and complex tasks`() {
        val router = ModelRouter(emptyList(), listOf("gemini"))
        assertEquals(TaskDifficulty.SIMPLE, router.classifyDifficulty("Open Calculator"))
        assertEquals(
            TaskDifficulty.COMPLEX,
            router.classifyDifficulty("Find 5 Instagram posts over 10000 likes and create a new collection")
        )
    }

    @Test
    fun `fallback switches to next provider on failure and malformed output`() = runTest {
        val failing = FakeProvider("groq", "llama-3.3") { _, _ ->
            error("HTTP 429 rate limit")
        }
        val malformed = FakeProvider("gemini", "gemini-flash") { _, _ ->
            AiCompletionResult("not json at all", "gemini", "gemini-flash", 10, 5, 20, 0.001)
        }
        val healthy = FakeProvider("openai", "gpt-4o-mini") { _, _ ->
            AiCompletionResult("""{"action":"tap","target":"OK"}""", "openai", "gpt-4o-mini", 20, 10, 30, 0.002)
        }

        val router = ModelRouter(listOf(failing, malformed, healthy), listOf("groq", "gemini", "openai"))
        val res = router.routeWithFallback(
            role = ModelRole.FAST_ACTION,
            prompt = "Tap OK",
            validator = { it.contains("{") && it.contains("action") }
        )

        assertTrue(res.isSuccess)
        assertEquals("openai", res.getOrThrow().providerId)
        assertEquals(2, failing.calls)
        assertEquals(2, malformed.calls)
        assertEquals(1, healthy.calls)
    }

    @Test
    fun `verifier disagreement triggers third model or user confirmation`() = runTest {
        val secondReject = FakeProvider("openai", "gpt-4o") { _, _ ->
            AiCompletionResult("""{"approved":false,"reason":"Wrong recipient"}""", "openai", "gpt-4o", 10, 5, 10, 0.001)
        }
        val thirdReject = FakeProvider("anthropic", "claude-3-5") { _, _ ->
            AiCompletionResult("""{"approved":false,"reason":"Unsafe send"}""", "anthropic", "claude-3-5", 10, 5, 10, 0.001)
        }
        val router = ModelRouter(listOf(secondReject, thirdReject), listOf("gemini", "openai", "anthropic"))
        val outcome = router.verifyImportantAction("gemini", "Check send") { resp ->
            if (resp.contains("false")) false to "Flagged" else true to ""
        }
        assertTrue(outcome is VerifierOutcome.Rejected)
        assertTrue((outcome as VerifierOutcome.Rejected).needsUserConfirmation)
    }

    @Test
    fun `cost tracker enforces call and cost limits`() = runTest {
        val cheap = FakeProvider("gemini", "flash") { _, _ ->
            AiCompletionResult("""{"action":"wait"}""", "gemini", "flash", 100, 50, 10, 0.06)
        }
        val tracker = TaskCostTracker(maxCalls = 2, maxTokens = 1000, maxCostUsd = 0.10)
        val router = ModelRouter(listOf(cheap), listOf("gemini"), costTracker = tracker)

        assertTrue(router.routeWithFallback(ModelRole.FAST_ACTION, "p1").isSuccess)
        assertTrue(router.routeWithFallback(ModelRole.FAST_ACTION, "p2").isSuccess)
        val third = router.routeWithFallback(ModelRole.FAST_ACTION, "p3")
        assertFalse(third.isSuccess)
        assertTrue(third.exceptionOrNull()?.message?.contains("limit") == true)
    }
}
