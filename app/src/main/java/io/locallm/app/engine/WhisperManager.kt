package io.locallm.app.engine

import io.locallm.app.App
import java.io.File

/**
 * 轻量语音转写：直接用内置的 whisper-cli（重打包为 libwhispercli.so），
 * 模型为 ggml-tiny/base/small 的 .bin，几十到几百 MB，不需要加载 3B 大模型。
 */
object WhisperManager {

    private val bin: File
        get() = File(App.ctx.applicationInfo.nativeLibraryDir, "libwhispercli.so")

    fun available(): Boolean = bin.exists() && model() != null

    fun model(): File? = ModelStore.listWhisper().firstOrNull()?.file

    /**
     * whisper 的日志（ggml / miniaudio / 解码器）走 stderr，结果走 stdout。
     * 以前把两路混在一起读，才会出现 “…read_audio_data: trying to decode with miniaudio” 这种脏文本。
     */
    fun transcribe(wav: File, lang: String = "zh", threads: Int = 4): String {
        val m = model() ?: error("还没有下载转写模型")
        require(wav.exists()) { "音频文件不存在" }
        val pb = ProcessBuilder(
            bin.absolutePath,
            "-m", m.absolutePath,
            "-f", wav.absolutePath,
            "-l", lang,
            "-nt",          // 不输出时间戳
            "-np",          // 不输出系统日志
            "-t", threads.toString(),
        )
        pb.directory(App.ctx.cacheDir)
        pb.redirectErrorStream(false)
        val p = pb.start()

        val err = StringBuilder()
        val drain = Thread {
            runCatching {
                p.errorStream.bufferedReader().forEachLine { line ->
                    if (err.length < 4000) err.append(line).append('\n')
                }
            }
        }.apply { isDaemon = true; start() }

        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        runCatching { drain.join(500) }
        if (code != 0) error("whisper 退出码 $code：${cleanTranscript(err.toString()).takeLast(180)}")
        val text = cleanTranscript(out)
        if (text.isBlank()) AppLog.error("whisper", "没有识别到内容：${err.takeLast(400)}")
        return text
    }

    /** 过滤 whisper / ggml / miniaudio 的非结果行，只留真正的转写文本 */
    fun cleanTranscript(raw: String): String {
        val noise = listOf(
            "read_audio_data", "miniaudio", "whisper_", "ggml_", "system_info",
            "load_time", "encode_time", "decode_time", "sample time", "acquire", "compute buffer",
        )
        val logPrefix = Regex("^(main:|init:|load:|encode:|decode:|error:|warning:|whisper_init|ggml_)", RegexOption.IGNORE_CASE)
        return raw.replace("\r", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { line ->
                val lower = line.lowercase()
                !line.startsWith("[") && !logPrefix.containsMatchIn(line) &&
                    noise.none { lower.contains(it) }
            }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
