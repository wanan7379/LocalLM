package io.locallm.desktop

import org.jsoup.Jsoup
import java.io.File

/** 抓取链接 → 简单问答语料（与 Android 端一致的思路） */
object Corpus {

    fun build(urls: String, chunksPerPage: Int = 4): File {
        val sb = StringBuilder()
        urls.lines().map { it.trim() }.filter { it.startsWith("http") }.forEach { url ->
            val doc = Jsoup.connect(url)
                .timeout(20_000)
                .userAgent("Mozilla/5.0 (LocalLM)")
                .get()
            val title = doc.title().ifBlank { url }
            val text = doc.body()?.text().orEmpty()
            text.chunked(600).take(chunksPerPage).forEachIndexed { i, chunk ->
                sb.append("### User: 《").append(title).append("》第 ").append(i + 1).append(" 部分讲了什么？\n")
                sb.append("### Assistant: ").append(chunk).append("\n\n")
            }
        }
        require(sb.isNotEmpty()) { "没有抓到有效内容" }
        val out = File(Engine.modelsDir, "corpus-${System.currentTimeMillis()}.txt")
        out.writeText(sb.toString())
        return out
    }
}
