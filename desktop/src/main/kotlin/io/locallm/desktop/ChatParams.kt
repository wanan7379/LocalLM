package io.locallm.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

/**
 * 对话参数：作用于「聚合接口模型」的每次请求（采样、思考、思考时联网补充）。
 * 存 `<root>/chat-params.json`，重启后保留。
 */
object ChatParams {

    var temperature by mutableStateOf(0.7)
    var maxTokens by mutableStateOf(768)
    var topP by mutableStateOf(0.95)
    var topK by mutableStateOf(40)
    var minP by mutableStateOf(0.05)
    var repeatPenalty by mutableStateOf(1.1)
    /** -1 = 每次随机 */
    var seed by mutableStateOf(-1)
    /** 思考链路：打开后模型先输出 reasoning_content 再给答案 */
    var thinking by mutableStateOf(true)
    /** 思考时联网补充资料：请求带 web_search=true，由网关先搜再注入上下文 */
    var webSearch by mutableStateOf(false)
    /** 检索方式：pre=先搜一次再答，think=边想边搜（多轮） */
    var searchMode by mutableStateOf("pre")
    /** think 模式最多几轮检索 */
    var searchRounds by mutableStateOf(2)
    /** 每次检索取几条结果 */
    var searchResults by mutableStateOf(3)

    private val file: File get() = File(Engine.root, "chat-params.json")

    fun load() {
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            temperature = o.optDouble("temperature", temperature).coerceIn(0.0, 2.0)
            maxTokens = o.optInt("max_tokens", maxTokens).coerceIn(64, 32768)
            topP = o.optDouble("top_p", topP).coerceIn(0.0, 1.0)
            topK = o.optInt("top_k", topK).coerceIn(0, 200)
            minP = o.optDouble("min_p", minP).coerceIn(0.0, 1.0)
            repeatPenalty = o.optDouble("repeat_penalty", repeatPenalty).coerceIn(0.5, 2.0)
            seed = o.optInt("seed", seed)
            thinking = o.optBoolean("thinking", thinking)
            webSearch = o.optBoolean("web_search", webSearch)
            searchMode = if (o.optString("web_search_mode") == "think") "think" else "pre"
            searchRounds = o.optInt("web_search_rounds", searchRounds).coerceIn(1, 5)
            searchResults = o.optInt("web_search_results", searchResults).coerceIn(1, 8)
        }.onFailure { Engine.appLog("E", "读取对话参数失败：${it.message}") }
    }

    fun save() {
        val o = JSONObject()
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .put("top_p", topP)
            .put("top_k", topK)
            .put("min_p", minP)
            .put("repeat_penalty", repeatPenalty)
            .put("seed", seed)
            .put("thinking", thinking)
            .put("web_search", webSearch)
            .put("web_search_mode", searchMode)
            .put("web_search_rounds", searchRounds)
            .put("web_search_results", searchResults)
        runCatching { file.writeText(o.toString()) }
    }

    fun reset() {
        temperature = 0.7
        maxTokens = 768
        topP = 0.95
        topK = 40
        minP = 0.05
        repeatPenalty = 1.1
        seed = -1
        thinking = true
        webSearch = false
        searchMode = "pre"
        searchRounds = 2
        searchResults = 3
        save()
    }

    /** 传给 /v1/models 与日志的一行摘要 */
    fun summary(): String = buildString {
        append("T=").append(temperature)
        append(" · max=").append(maxTokens)
        append(" · top_p=").append(topP)
        append(" · top_k=").append(topK)
        append(if (thinking) " · 思考" else " · 直答")
        if (webSearch) append(if (searchMode == "think") " · 边想边搜×$searchRounds" else " · 联网补充")
    }
}
