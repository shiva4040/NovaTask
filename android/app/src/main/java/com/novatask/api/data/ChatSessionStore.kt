package com.novatask.api.data

import android.content.Context
import com.novatask.api.ui.NovaChatMessage
import org.json.JSONArray
import org.json.JSONObject

data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<NovaChatMessage>
)

class ChatSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("novatask_chats", Context.MODE_PRIVATE)

    fun loadAll(): List<ChatSession> {
        val raw = prefs.getString("sessions_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val msgsArr = o.optJSONArray("messages") ?: JSONArray()
                    val msgs = buildList {
                        for (j in 0 until msgsArr.length()) {
                            val m = msgsArr.getJSONObject(j)
                            add(
                                NovaChatMessage(
                                    id = m.optString("id", "$j"),
                                    isUser = m.optBoolean("isUser", false),
                                    text = m.optString("text", ""),
                                    stepTag = m.optString("stepTag", "").ifBlank { null }
                                )
                            )
                        }
                    }
                    add(
                        ChatSession(
                            id = o.optString("id", "$i"),
                            title = o.optString("title", "New Chat"),
                            updatedAt = o.optLong("updatedAt", 0L),
                            messages = msgs
                        )
                    )
                }
            }.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun upsertSession(session: ChatSession): List<ChatSession> {
        val current = loadAll().filterNot { it.id == session.id }.toMutableList()
        current.add(0, session)
        val trimmed = current.take(30)
        saveAll(trimmed)
        return trimmed
    }

    fun deleteSession(id: String): List<ChatSession> {
        val updated = loadAll().filterNot { it.id == id }
        saveAll(updated)
        return updated
    }

    private fun saveAll(list: List<ChatSession>) {
        val arr = JSONArray()
        list.forEach { s ->
            val msgsArr = JSONArray()
            s.messages.takeLast(80).forEach { m ->
                msgsArr.put(
                    JSONObject().apply {
                        put("id", m.id)
                        put("isUser", m.isUser)
                        put("text", m.text)
                        put("stepTag", m.stepTag ?: "")
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("updatedAt", s.updatedAt)
                    put("messages", msgsArr)
                }
            )
        }
        prefs.edit().putString("sessions_json", arr.toString()).apply()
    }
}
