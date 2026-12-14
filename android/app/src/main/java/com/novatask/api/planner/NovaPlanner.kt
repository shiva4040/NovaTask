package com.novatask.api.planner

import com.novatask.api.ai.ModelRole
import com.novatask.api.ai.ModelRouter
import org.json.JSONArray
import org.json.JSONObject

data class PlanValidationResult(
    val valid: Boolean,
    val errors: List<String>
)

object PlanValidator {
    val allowedActions = setOf(
        "open_app", "tap", "long_press", "input_text", "swipe",
        "wait", "read", "back", "home", "open_settings", "open_url"
    )

    private val vaguePatterns = listOf(
        "set up", "configure everything", "handle it", "do the rest", "complete task", "manage account"
    )

    fun validate(steps: List<AtomicPlanStep>): PlanValidationResult {
        if (steps.isEmpty()) {
            return PlanValidationResult(false, listOf("Plan has 0 steps."))
        }
        val errors = mutableListOf<String>()
        steps.forEachIndexed { idx, s ->
            val act = s.actionType.lowercase().trim()
            if (act !in allowedActions) {
                errors.add("Step ${idx + 1}: invalid action_type '$act' (must be one atomic action).")
            }
            if (s.description.isBlank()) {
                errors.add("Step ${idx + 1}: missing plain sentence description.")
            }
            if (s.successCheck.isBlank()) {
                errors.add("Step ${idx + 1}: missing success_check.")
            }
            val descLower = s.description.lowercase()
            if (vaguePatterns.any { descLower.contains(it) }) {
                errors.add("Step ${idx + 1}: vague step '${s.description}' must be split into smaller atomic steps.")
            }
            if ((descLower.contains(" and then ") || descLower.contains(" & ")) && act in setOf("tap", "input_text", "open_app")) {
                errors.add("Step ${idx + 1}: combines multiple actions in one step.")
            }
        }
        return PlanValidationResult(errors.isEmpty(), errors)
    }
}

class NovaPlanner(private val router: ModelRouter) {

    fun buildPlannerPrompt(goal: String, currentScreenSummary: String = ""): String {
        val screenNote = if (currentScreenSummary.isNotBlank()) "\nCurrentScreen:\n$currentScreenSummary" else ""
        return """You are NovaTask Planner. Break the user's goal into a numbered list of ATOMIC steps BEFORE touching the phone.
Rules:
- Every step MUST have EXACTLY ONE action from: open_app, tap, long_press, input_text, swipe, wait, read, back, home, open_settings, open_url.
- NEVER combine two actions in one step (e.g. never "tap search and type").
- Reject vague steps like "set up account" — split them into concrete taps/inputs.
- Every step MUST include "success_check" describing what should be visible on screen if it worked.
- Mark "is_risky": true for sending messages, payments, deleting data, or changing settings.

Worked Example 1 (Simple):
Goal: "Open Calculator"
{"steps":[{"step_number":1,"description":"Going to Home screen.","action_type":"home","target":"","text":"","direction":"up","success_check":"Home launcher icons visible","is_risky":false},{"step_number":2,"description":"Opening the App Drawer.","action_type":"swipe","target":"","text":"","direction":"up","success_check":"App Drawer list visible","is_risky":false},{"step_number":3,"description":"Tapping Calculator.","action_type":"tap","target":"Calculator","text":"","direction":"up","success_check":"Calculator keypad visible","is_risky":false}]}

Worked Example 2 (Splitting a vague step):
Goal: "Set up Wi-Fi" -> DO NOT output "set up Wi-Fi". Split into:
{"steps":[{"step_number":1,"description":"Opening Wi-Fi settings.","action_type":"open_settings","target":"wifi","text":"","direction":"up","success_check":"Wi-Fi toggle list visible","is_risky":true},{"step_number":2,"description":"Reading Wi-Fi network status.","action_type":"read","target":"Wi-Fi","text":"","direction":"up","success_check":"Connected network name visible","is_risky":false}]}

Return ONLY valid JSON:
{"steps":[{"step_number":1,"description":"...","action_type":"...","target":"...","text":"...","direction":"up","success_check":"...","is_risky":false}]}
Goal: $goal$screenNote"""
    }

    suspend fun createValidatedPlan(goal: String, currentScreenSummary: String = ""): Result<List<AtomicPlanStep>> {
        val prompt = buildPlannerPrompt(goal, currentScreenSummary)
        val firstRes = router.routeWithFallback(
            role = ModelRole.PLANNER,
            prompt = prompt,
            maxTokens = 1200,
            validator = { parseStepsSafe(it).isNotEmpty() }
        )
        val raw = firstRes.getOrElse { return Result.failure(it) }.text
        val parsed = parseStepsSafe(raw)
        val check = PlanValidator.validate(parsed)
        if (check.valid) return Result.success(parsed)

        // Send back for repair once
        val repairPrompt = """$prompt

Your previous plan failed validation with these errors:
${check.errors.joinToString("\n")}
Fix all errors and return ONLY valid JSON."""
        val repairRes = router.routeWithFallback(
            role = ModelRole.PLANNER,
            prompt = repairPrompt,
            maxTokens = 1200,
            validator = { parseStepsSafe(it).isNotEmpty() }
        ).getOrElse { return Result.success(parsed) }

        val repaired = parseStepsSafe(repairRes.text)
        return if (repaired.isNotEmpty()) Result.success(repaired) else Result.success(parsed)
    }

    fun parseStepsSafe(raw: String): List<AtomicPlanStep> {
        return try {
            val trimmed = raw.trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            val json = if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("steps") ?: JSONArray()
            (0 until arr.length()).map { i ->
                val s = arr.getJSONObject(i)
                val desc = s.optString("description", "").trim()
                val act = s.optString("action_type", "wait").trim().lowercase()
                val tgt = s.optString("target", "").trim()
                val txt = s.optString("text", "").trim()
                AtomicPlanStep(
                    stepNumber = s.optInt("step_number", i + 1),
                    description = desc,
                    actionType = act,
                    target = tgt,
                    text = txt,
                    direction = s.optString("direction", "up").trim(),
                    successCheck = s.optString("success_check", "").trim(),
                    isRisky = s.optBoolean("is_risky", false) || RiskyActionGuard.isRisky(act, desc, tgt, txt)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
