package io.locallm.app.engine

import io.locallm.app.App

/**
 * 对话参数：作用于「聚合接口模型」的每次请求（采样、思考、思考时联网补充）。
 * 存在 SharedPreferences，改完立即生效、重启保留。
 */
object ChatParams {

    private const val PREF = "chat"

    private fun p() = App.ctx.getSharedPreferences(PREF, 0)

    fun temperature(): Double = p().getFloat("temperature", 0.7f).toDouble()

    fun setTemperature(v: Double) = p().edit().putFloat("temperature", v.toFloat()).apply()

    fun maxTokens(): Int = p().getInt("max_tokens", 768)

    fun setMaxTokens(v: Int) = p().edit().putInt("max_tokens", v).apply()

    fun topP(): Double = p().getFloat("top_p", 0.95f).toDouble()

    fun setTopP(v: Double) = p().edit().putFloat("top_p", v.toFloat()).apply()

    fun topK(): Int = p().getInt("top_k", 40)

    fun setTopK(v: Int) = p().edit().putInt("top_k", v).apply()

    fun minP(): Double = p().getFloat("min_p", 0.05f).toDouble()

    fun setMinP(v: Double) = p().edit().putFloat("min_p", v.toFloat()).apply()

    fun repeatPenalty(): Double = p().getFloat("repeat_penalty", 1.1f).toDouble()

    fun setRepeatPenalty(v: Double) = p().edit().putFloat("repeat_penalty", v.toFloat()).apply()

    /** -1 = 每次随机 */
    fun seed(): Int = p().getInt("seed", -1)

    fun setSeed(v: Int) = p().edit().putInt("seed", v).apply()

    /** 思考链路：打开后模型先输出 reasoning_content 再作答 */
    fun thinking(): Boolean = p().getBoolean("thinking", true)

    fun setThinking(v: Boolean) = p().edit().putBoolean("thinking", v).apply()

    /** 思考时联网补充资料：请求带 web_search=true，由网关搜完注入上下文 */
    fun webSearch(): Boolean = p().getBoolean("web_search", false)

    fun setWebSearch(v: Boolean) = p().edit().putBoolean("web_search", v).apply()

    /** 检索方式：pre=先搜一次再答，think=边想边搜（多轮） */
    fun searchMode(): String = if (p().getString("web_search_mode", "pre") == "think") "think" else "pre"

    fun setSearchMode(v: String) = p().edit().putString("web_search_mode", v).apply()

    /** think 模式最多几轮检索 */
    fun searchRounds(): Int = p().getInt("web_search_rounds", 2).coerceIn(1, 5)

    fun setSearchRounds(v: Int) = p().edit().putInt("web_search_rounds", v.coerceIn(1, 5)).apply()

    /** 每次检索取几条结果 */
    fun searchResults(): Int = p().getInt("web_search_results", 3).coerceIn(1, 8)

    fun setSearchResults(v: Int) = p().edit().putInt("web_search_results", v.coerceIn(1, 8)).apply()

    fun reset() {
        p().edit()
            .putFloat("temperature", 0.7f)
            .putInt("max_tokens", 768)
            .putFloat("top_p", 0.95f)
            .putInt("top_k", 40)
            .putFloat("min_p", 0.05f)
            .putFloat("repeat_penalty", 1.1f)
            .putInt("seed", -1)
            .putBoolean("thinking", true)
            .putBoolean("web_search", false)
            .putString("web_search_mode", "pre")
            .putInt("web_search_rounds", 2)
            .putInt("web_search_results", 3)
            .apply()
    }

    /** 界面上的一句话摘要 */
    fun summary(): String = buildString {
        append("T=").append(temperature())
        append(" · max=").append(maxTokens())
        append(" · top_p=").append(topP())
        append(" · top_k=").append(topK())
        append(if (thinking()) " · 思考" else " · 直答")
        if (webSearch()) append(if (searchMode() == "think") " · 边想边搜×${searchRounds()}" else " · 联网补充")
    }
}
