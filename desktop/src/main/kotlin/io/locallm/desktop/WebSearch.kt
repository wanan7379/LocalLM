package io.locallm.desktop

import java.net.URLEncoder

/**
 * 轻量联网搜索：DuckDuckGo HTML 版，无需 API Key。
 * 结果只作为对话上下文注入，不经过任何第三方模型。
 */
object WebSearch {

    data class Result(val title: String, val url: String, val snippet: String)

    var enabled: Boolean = false

    fun search(query: String, limit: Int = 5): List<Result> {
        if (query.isBlank()) return emptyList()
        val q = URLEncoder.encode(query, "UTF-8")
        val html = runCatching {
            Engine.fetchText("https://html.duckduckgo.com/html/?q=$q&kl=cn-zh")
        }.getOrElse {
            runCatching { Engine.fetchText("https://lite.duckduckgo.com/lite/?q=$q") }.getOrDefault("")
        }
        return parse(html).take(limit)
    }

    private val linkRe = Regex(
        """<a[^>]+class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val snippetRe = Regex(
        """<a[^>]+class="result__snippet"[^>]*>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private fun parse(html: String): List<Result> {
        if (html.isBlank()) return emptyList()
        val snippets = snippetRe.findAll(html).map { clean(it.groupValues[1]) }.toList()
        return linkRe.findAll(html).mapIndexed { i, m ->
            Result(
                title = clean(m.groupValues[2]),
                url = decodeUrl(m.groupValues[1]),
                snippet = snippets.getOrElse(i) { "" },
            )
        }.filter { it.title.isNotBlank() && it.url.startsWith("http") }.toList()
    }

    private fun decodeUrl(raw: String): String {
        val u = raw.substringAfter("uddg=", raw)
        return try {
            java.net.URLDecoder.decode(u.substringBefore('&'), "UTF-8")
        } catch (_: Exception) {
            u
        }.let { if (it.startsWith("//")) "https:$it" else it }
    }

    private fun clean(raw: String): String = raw
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    /** 拼成给模型看的上下文；搜索失败返回空串 */
    fun context(query: String, limit: Int = 5): String {
        val list = runCatching { search(query, limit) }.getOrDefault(emptyList())
        if (list.isEmpty()) return ""
        val sb = StringBuilder("以下是实时联网搜索结果，请结合结果回答，并在末尾标注引用的链接：\n")
        list.forEachIndexed { i, r ->
            sb.append(i + 1).append(". ").append(r.title).append('\n')
            sb.append("   ").append(r.url).append('\n')
            if (r.snippet.isNotBlank()) sb.append("   ").append(r.snippet).append('\n')
        }
        return sb.toString().take(3000)
    }
}
