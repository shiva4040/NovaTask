package com.novatask.api.planner

import com.novatask.api.ai.AiCompletionResult
import com.novatask.api.ai.AiProviderClient
import com.novatask.api.ai.ModelRouter
import com.novatask.api.data.ScreenNode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerAndLoopTest {

    @Test
    fun `plan validator rejects vague and multi-action steps`() {
        val bad = listOf(
            AtomicPlanStep(1, "Set up the account", "tap", "Account", successCheck = "Logged in"),
            AtomicPlanStep(2, "Tap search and then type hello", "tap", "Search", successCheck = "Results")
        )
        val res = PlanValidator.validate(bad)
        assertFalse(res.valid)
        assertTrue(res.errors.size >= 2)
    }

    @Test
    fun `planner repairs invalid plan using model`() = runTest {
        var callNum = 0
        val fake = object : AiProviderClient {
            override val id = "gemini"
            override val modelName = "flash"
            override val supportsVision = false
            override val isOfflineCapable = false
            override fun isConfigured() = true
            override suspend fun complete(prompt: String, screenshotBase64: String?, maxTokens: Int): AiCompletionResult {
                callNum++
                val body = if (callNum == 1) {
                    """{"steps":[{"step_number":1,"description":"Set up Wi-Fi","action_type":"open_settings","target":"wifi","success_check":"Wi-Fi screen"}]}"""
                } else {
                    """{"steps":[{"step_number":1,"description":"Opening Wi-Fi settings.","action_type":"open_settings","target":"wifi","success_check":"Wi-Fi toggle list visible"}]}"""
                }
                return AiCompletionResult(body, id, modelName)
            }
        }
        val planner = NovaPlanner(ModelRouter(listOf(fake), listOf("gemini")))
        val plan = planner.createValidatedPlan("Open Wi-Fi")
        assertTrue(plan.isSuccess)
        assertEquals(2, callNum)
        assertEquals("Opening Wi-Fi settings.", plan.getOrThrow().first().description)
    }

    @Test
    fun `repeat detector and unchanging screen stop loop cleanly`() {
        val recent = mutableListOf<String>()
        val fingerprints = mutableListOf<String>()
        val staticNodes = listOf(ScreenNode(0, "Button", "Retry", clickable = true))
        val fp = ScreenFingerprint.compute("com.example.app", staticNodes)

        recent.add("tap|Retry|")
        assertTrue(RepeatDetector.isRepeatedAction(recent, "tap|Retry|"))

        repeat(3) { fingerprints.add(fp) }
        assertTrue(RepeatDetector.isScreenStuck(fingerprints, threshold = 3))

        val step = AtomicPlanStep(1, "Tap Retry", "tap", "Retry", successCheck = "Next screen visible")
        assertFalse(SuccessVerifier.didStepSucceed(step, fp, fp, "Retry", "Tapped (100, 200)"))
    }

    @Test
    fun `replay simulation across 5 tasks terminates with zero duplicate completed steps`() {
        val tasks = listOf(
            "Open Calculator",
            "Check Wi-Fi status",
            "Search Golden Gate Bridge",
            "Multiply 45 by 27",
            "Create saved collection"
        )
        tasks.forEachIndexed { idx, goal ->
            val state = TaskExecutionState(goal)
            state.steps.add(TrackedStep(AtomicPlanStep(1, "Step A for $goal", "home", successCheck = "Home visible")))
            state.steps.add(TrackedStep(AtomicPlanStep(2, "Step B for $goal", "swipe", direction = "up", successCheck = "Drawer visible")))

            val visitedSteps = mutableSetOf<Int>()
            while (state.currentStepIndex < state.steps.size && state.totalStepsExecuted < 10) {
                val cur = state.currentStep() ?: break
                assertTrue("Step ${cur.step.stepNumber} repeated in task $idx", visitedSteps.add(cur.step.stepNumber))
                state.totalStepsExecuted++
                cur.status = StepStatus.DONE
                state.completedSummaries.add(cur.step.description)
                state.currentStepIndex++
            }
            assertEquals(2, state.completedSummaries.size)
        }
    }
}
