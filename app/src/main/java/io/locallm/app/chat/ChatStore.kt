package io.locallm.app.chat

import io.locallm.app.App
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChatMsg(
    val id: Long = System.nanoTime(),
    val role: String,
    val content: String,
    val reasoning: String = "",
    val images: List<String> = emptyList(),
    val audioUri: String? = null,
    val streaming: Boolean = false,
)

data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMsg>,
)

/** 会话的本地持久化（应用私有目录 sessions.json） */
object ChatStore {

    private fun file(): File = File(App.ctx.filesDir, "sessions.json")

    fun load(): List<ChatSession> = try {
        val f = file()
        if (!f.exists()) emptyList() else parse(JSONArray(f.readText(Charsets.UTF_8)))
    } catch (_: Exception) {
        emptyList()
    }

    fun save(sessions: List<ChatSession>) {
        try {
            file().writeText(toJson(sessions).toString(), Charsets.UTF_8)
        } catch (_: Exception) {
            // 持久化失败不影响当前会话
        }
    }

    private fun toJson(sessions: List<ChatSession>): JSONArray {
        val arr = JSONArray()
        sessions.forEach { s ->
            val msgs = JSONArray()
            s.messages.forEach { m ->
                val imgs = JSONArray()
                m.images.forEach { imgs.put(it) }
                msgs.put(
                    JSONObject()
                        .put("role", m.role)
                        .put("content", m.content)
                        .put("reasoning", m.reasoning)
                        .put("images", imgs)
                        .put("audioUri", m.audioUri ?: JSONObject.NULL),
                )
            }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("updatedAt", s.updatedAt)
                    .put("messages", msgs),
            )
        }
        return arr
    }

    private fun parse(arr: JSONArray): List<ChatSession> {
        val out = ArrayList<ChatSession>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val msgs = ArrayList<ChatMsg>()
            val ma = o.optJSONArray("messages") ?: JSONArray()
            for (j in 0 until ma.length()) {
                val m = ma.optJSONObject(j) ?: continue
                val imgs = ArrayList<String>()
                val ia = m.optJSONArray("images") ?: JSONArray()
                for (k in 0 until ia.length()) imgs.add(ia.optString(k))
                if (imgs.isEmpty() && !m.isNull("imageUri")) {
                    m.optString("imageUri").ifBlank { null }?.let { imgs.add(it) }
                }
                msgs.add(
                    ChatMsg(
                        role = m.optString("role", "user"),
                        content = m.optString("content", ""),
                        reasoning = m.optString("reasoning", ""),
                        images = imgs,
                        audioUri = if (m.isNull("audioUri")) null else m.optString("audioUri").ifBlank { null },
                    ),
                )
            }
            out.add(
                ChatSession(
                    id = o.optString("id"),
                    title = o.optString("title", "新会话"),
                    updatedAt = o.optLong("updatedAt", 0L),
                    messages = msgs,
                ),
            )
        }
        return out
    }
}
