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

    /** @param lang zh / en / auto */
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
        pb.redirectErrorStream(true)
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code != 0) error("whisper 退出码 $code：${out.takeLast(180)}")
        return out.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .trim()
    }
}
