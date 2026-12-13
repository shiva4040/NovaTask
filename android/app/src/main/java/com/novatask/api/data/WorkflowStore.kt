package com.novatask.api.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedWorkflow(
    val id: String,
    val goal: String,
    val savedAtMs: Long,
    val steps: List<ReActTurn>,
    val summary: String
)

/**
 * Persists successful ReAct executions automatically so users can inspect every step and re-run them.
 */
class WorkflowStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("novatask_workflows", Context.MODE_PRIVATE)

    fun loadAll(): List<SavedWorkflow> {
        val raw = prefs.getString(KEY_WORKFLOWS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
                val steps = (0 until stepsArr.length()).mapNotNull { j ->
                    val s = stepsArr.optJSONObject(j) ?: return@mapNotNull null
                    ReActTurn(
                        step = s.optInt("step", j + 1),
                        thought = s.optString("thought", ""),
                        action = s.optString("action", ""),
                        target = s.optString("target", ""),
                        text = s.optString("text", ""),
                        x = s.optInt("x", 0),
                        y = s.optInt("y", 0),
                        done = s.optBoolean("done", false),
                        summary = s.optString("summary", ""),
                        observation = s.optString("observation", "")
                    )
                }
                SavedWorkflow(
                    id = obj.optString("id", ""),
                    goal = obj.optString("goal", ""),
                    savedAtMs = obj.optLong("savedAtMs", 0L),
                    steps = steps,
                    summary = obj.optString("summary", "")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveSuccessfulWorkflow(goal: String, steps: List<ReActTurn>, summary: String): List<SavedWorkflow> {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank() || steps.isEmpty()) return loadAll()
        val current = loadAll().filterNot { it.goal.equals(cleanGoal, ignoreCase = true) }.toMutableList()
        current.add(
            0,
            SavedWorkflow(
                id = "${System.currentTimeMillis()}",
                goal = cleanGoal,
                savedAtMs = System.currentTimeMillis(),
                steps = steps,
                summary = summary
            )
        )
        val trimmed = current.take(50)
        persist(trimmed)
        return trimmed
    }

    fun deleteById(id: String): List<SavedWorkflow> {
        val updated = loadAll().filterNot { it.id == id }
        persist(updated)
        return updated
    }

    private fun persist(list: List<SavedWorkflow>) {
        val arr = JSONArray()
        for (wf in list) {
            val stepsArr = JSONArray()
            for (s in wf.steps) {
                stepsArr.put(
                    JSONObject().apply {
                        put("step", s.step)
                        put("thought", s.thought)
                        put("action", s.action)
                        put("target", s.target)
                        put("text", s.text)
                        put("x", s.x)
                        put("y", s.y)
                        put("done", s.done)
                        put("summary", s.summary)
                        put("observation", s.observation)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", wf.id)
                    put("goal", wf.goal)
                    put("savedAtMs", wf.savedAtMs)
                    put("steps", stepsArr)
                    put("summary", wf.summary)
                }
            )
        }
        prefs.edit().putString(KEY_WORKFLOWS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_WORKFLOWS = "saved_workflows_json"
    }
}
