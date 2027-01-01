package io.locallm.app.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI 的 `content` 既可以是字符串，也可以是多模态数组
 * （`[{"type":"text"},{"type":"image_url"}]`），有的客户端还会套成多层数组。
 * 网关用它把「用户到底问了什么」拍平成纯文本，供联网检索与检索规划使用。
 */
object PromptContent {

    private const val MAX_DEPTH = 6

    /** 把任意 content 值拍平成文本 */
    fun text(value: Any?): String = flatten(value, 0)

    /** 一条消息的文本；工具调用消息只有 tool_calls，也拼出来 */
    fun ofMessage(msg: JSONObject?): String {
        if (msg == null) return ""
        val content = text(msg.opt("content"))
        if (content.isNotBlank()) return content
        val calls = msg.optJSONArray("tool_calls") ?: return content
        return (0 until calls.length()).joinToString("\n") { i ->
            val fn = calls.optJSONObject(i)?.optJSONObject("function") ?: return@joinToString ""
            "${fn.optString("name")} ${fn.optString("arguments")}"
        }.trim()
    }

    /** 最后一条用户消息的文本，取不到返回空串 */
    fun lastUser(msgs: JSONArray?): String {
        if (msgs == null) return ""
        for (i in msgs.length() - 1 downTo 0) {
            val m = msgs.optJSONObject(i) ?: continue
            if (m.optString("role") != "user") continue
            val t = ofMessage(m)
            if (t.isNotBlank()) return t
        }
        return ""
    }

    private fun flatten(value: Any?, depth: Int): String {
        if (value == null || value == JSONObject.NULL || depth > MAX_DEPTH) return ""
        return when (value) {
            is String -> value
            is JSONArray -> (0 until value.length())
                .map { flatten(value.opt(it), depth + 1) }
                .filter { it.isNotBlank() }
                .joinToString("\n")
            is JSONObject -> part(value, depth)
            else -> value.toString()
        }
    }

    private fun part(obj: JSONObject, depth: Int): String = when (obj.optString("type").lowercase()) {
        "text", "input_text", "output_text" -> obj.optString("text")
        "image_url", "image", "input_image" -> "[图片]"
        "input_audio", "audio" -> "[音频]"
        "file", "input_file" -> "[文件]"
        else -> {
            // 没有 type 或类型不认识时，退一步看有没有嵌套的 text / content
            val nested = obj.opt("text") ?: obj.opt("content")
            if (nested == null || nested == JSONObject.NULL) "" else flatten(nested, depth + 1)
        }
    }
}
