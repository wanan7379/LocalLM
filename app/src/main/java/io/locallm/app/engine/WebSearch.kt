package io.locallm.app.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 轻量联网搜索：DuckDuckGo HTML 版，不需要 API Key。
 * 结果只注入到对话上下文，不上传任何用户数据。
 */
object WebSearch {

    data class Result(val title: String, val url: String, val snippet: String)

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun fetch(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/122 Mobile Safari/537.36")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
    }

    fun search(query: String, limit: Int = 5): List<Result> {
        if (query.isBlank()) return emptyList()
        val q = URLEncoder.encode(query, "UTF-8")
        val html = runCatching { fetch("https://html.duckduckgo.com/html/?q=$q&kl=cn-zh") }
            .getOrElse { runCatching { fetch("https://lite.duckduckgo.com/lite/?q=$q") }.getOrDefault("") }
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
            Result(clean(m.groupValues[2]), decodeUrl(m.groupValues[1]), snippets.getOrElse(i) { "" })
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
