package io.locallm.desktop

import org.jsoup.Jsoup
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 训练语料：本地文件 + 链接 → 问答式纯文本（与 Android 端同一格式）。
 * 只做清洗、切段、去重，不判断内容质量；语料太少会直接报错。
 */
object Corpus {

    /** 一个语料来源：标题用于拼问题，正文参与切段 */
    data class Source(val title: String, val text: String)

    data class Result(val file: File, val chars: Int, val chunks: Int, val sources: Int)

    /** 折叠空白与空行，保留可读正文 */
    fun clean(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')
            .replace('\u00A0', ' ')
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    /** 去掉 markdown 记号、代码块、图片链接，避免把符号学进模型 */
    fun stripMarkup(text: String): String = text
        .replace(Regex("(?s)```.*?```"), " ")
        .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), " ")
        .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)")) { it.groupValues[1] }
        .replace(Regex("[#>*`_|]{1,}"), " ")
        .let { clean(it) }

    /** 按字符切段：优先在行边界断开，单行过长再硬切 */
    fun chunks(text: String, chunkChars: Int): List<String> {
        val size = chunkChars.coerceIn(120, 4000)
        val out = ArrayList<String>()
        val buf = StringBuilder()
        clean(text).split('\n').forEach { line ->
            if (line.length > size) {
                if (buf.isNotBlank()) {
                    out.add(buf.toString().trim())
                    buf.clear()
                }
                line.chunked(size).forEach { if (it.isNotBlank()) out.add(it.trim()) }
                return@forEach
            }
            if (buf.isNotEmpty() && buf.length + line.length > size) {
                out.add(buf.toString().trim())
                buf.clear()
            }
            buf.append(line).append('\n')
        }
        if (buf.isNotBlank()) out.add(buf.toString().trim())
        return out
    }

    /**
     * 生成数据集文本：`问：《标题》相关内容（第 N 段）是什么？` + `答：…`
     * 返回 (文本, 段数)；同一段内容跨来源只保留一次。
     */
    fun dataset(sources: List<Source>, chunkChars: Int, chunksPerPage: Int): Pair<String, Int> {
        val sb = StringBuilder()
        val seen = HashSet<String>()
        var count = 0
        sources.forEach { src ->
            val title = src.title.ifBlank { "文档" }.take(60)
            chunks(src.text, chunkChars).take(chunksPerPage.coerceAtLeast(1))
                .forEachIndexed { i, c ->
                    if (c.length < 40 || !seen.add(c.take(80))) return@forEachIndexed
                    sb.append("问：《").append(title).append("》相关内容（第").append(i + 1)
                        .append("段）是什么？\n答：").append(c).append("\n\n")
                    count++
                }
        }
        return sb.toString() to count
    }

    /** 读本地文件（txt / md / jsonl 等文本），跳过太短的 */
    fun readFiles(files: List<File>, onLog: (String) -> Unit): List<Source> {
        val out = ArrayList<Source>()
        files.forEach { f ->
            runCatching {
                val raw = f.readText()
                val text = stripMarkup(raw)
                if (text.length < 40) {
                    onLog("跳过（内容太少 ${text.length} 字符）：${f.name}")
                } else {
                    out.add(Source(f.nameWithoutExtension, text))
                    onLog("读取 ${text.length} 字符：${f.name}")
                }
            }.onFailure { onLog("读取失败 ${f.name}：${it.message}") }
        }
        return out
    }

    /** 抓链接：jsoup 拉正文，失败只记日志不影响其它来源 */
    fun crawl(urls: List<String>, onLog: (String) -> Unit): List<Source> {
        val out = ArrayList<Source>()
        urls.forEachIndexed { i, url ->
            onLog("抓取 ${i + 1}/${urls.size}：$url")
            runCatching {
                val doc = Jsoup.connect(url)
                    .timeout(20_000)
                    .userAgent("Mozilla/5.0 (LocalLM)")
                    .get()
                val text = stripMarkup(doc.body()?.text().orEmpty())
                if (text.length < 40) {
                    onLog("跳过（内容太少）：$url")
                } else {
                    out.add(Source(doc.title().ifBlank { url }, text))
                    onLog("抓到 ${text.length} 字符：${doc.title().ifBlank { url }}")
                }
            }.onFailure { onLog("抓取失败 $url：${it.message}") }
        }
        return out
    }

    /** 解析用户输入的链接（每行一个） */
    fun parseUrls(raw: String): List<String> =
        raw.lines().map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }

    /** 写数据集文件到 `<root>/datasets/dataset-<时间>.txt` */
    fun build(
        sources: List<Source>,
        chunkChars: Int,
        chunksPerPage: Int,
        outDir: File = File(Engine.root, "datasets"),
    ): Result {
        val (text, chunks) = dataset(sources, chunkChars, chunksPerPage)
        require(chunks > 0 && text.length >= 200) {
            "训练语料太少（${text.length} 字符，${chunks} 段），多给点正文或调小分块"
        }
        outDir.mkdirs()
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(outDir, "dataset-$ts.txt")
        file.writeText(text, Charsets.UTF_8)
        return Result(file = file, chars = text.length, chunks = chunks, sources = sources.size)
    }
}
