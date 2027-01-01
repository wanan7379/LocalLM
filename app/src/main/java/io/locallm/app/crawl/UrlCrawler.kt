package io.locallm.app.crawl

import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.util.concurrent.TimeUnit

data class Page(val url: String, val title: String, val text: String)

/**
 * 把 URL 列表抓成纯文本。
 * - HTML 走 jsoup，剔除脚本/导航等噪声，优先取 article/main
 * - 纯文本/markdown 直接使用
 */
object UrlCrawler {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    fun fetch(url: String): Page {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("响应为空")
            val ctype = body.contentType()?.toString() ?: ""
            val raw = body.string()

            if (ctype.contains("html", true) || raw.trimStart().startsWith("<")) {
                return parseHtml(url, raw)
            }
            val text = raw.lines().joinToString("\n") { it.trimEnd() }
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
            return Page(url, url.substringAfterLast('/').ifBlank { url }, text)
        }
    }

    private fun parseHtml(url: String, html: String): Page {
        val doc = Jsoup.parse(html, url)
        doc.select("script, style, noscript, nav, header, footer, aside, form, iframe, svg, button").remove()

        val title = doc.title().ifBlank { url }
        val root = doc.selectFirst("article")
            ?: doc.selectFirst("main")
            ?: doc.selectFirst("[role=main]")
            ?: doc.body()

        val paragraphs = root.select("h1, h2, h3, h4, p, li, blockquote, pre, td")
            .map { it.text().trim() }
            .filter { it.length >= 8 }

        val text = if (paragraphs.isNotEmpty()) {
            paragraphs.joinToString("\n")
        } else {
            root.text()
        }
        return Page(url, title, text.replace(Regex("\n{3,}"), "\n\n").trim())
    }

    /** 按段落聚合成近似固定长度的块 */
    fun chunk(text: String, chunkChars: Int): List<String> {
        if (text.length <= chunkChars) return listOf(text)
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (para in text.split('\n')) {
            if (sb.length + para.length + 1 > chunkChars && sb.isNotEmpty()) {
                out.add(sb.toString().trim())
                sb.setLength(0)
            }
            sb.append(para.trim()).append('\n')
        }
        if (sb.isNotBlank()) out.add(sb.toString().trim())
        return out.filter { it.isNotBlank() }
    }

    /**
     * 生成训练用的纯文本数据集。
     * 文本模型做增量训练，这里用“问题/回答”包装每个块，
     * 既保留原文知识，又让模型学到“被问到该主题时应复述这些内容”。
     */
    fun buildDataset(pages: List<Page>, chunkChars: Int, chunksPerPage: Int = 20): String {
        val sb = StringBuilder()
        val seen = HashSet<String>()
        for (p in pages) {
            val title = p.title.ifBlank { "文档" }.take(60)
            val chunks = chunk(p.text, chunkChars)
                .take(chunksPerPage.coerceAtLeast(1))
            chunks.forEachIndexed { i, c ->
                // 同一段内容跨来源只保留一次：链接与本地文件常常有重复正文
                if (c.length < 40 || !seen.add(c.take(80))) return@forEachIndexed
                sb.append("问：《").append(title).append("》相关内容（第")
                    .append(i + 1).append("段）是什么？\n")
                sb.append("答：").append(c).append("\n\n")
            }
        }
        return sb.toString()
    }

    fun readLocal(file: File): String = file.readText(Charsets.UTF_8)
}
