package io.locallm.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

/**
 * 桌面端训练参数：写 `<root>/train-params.json`，重启后还在。
 * 与 Android 的 TrainManager 对齐（llama-finetune 全参微调），平台没内置训练器时
 * 可以用 `trainerPath` 指向自己的二进制。
 */
object TrainParams {

    /** 训练轮数 */
    var epochs by mutableStateOf(1)
    /** 训练上下文长度，同时用于 -c / -b / -ub */
    var ctxSize by mutableStateOf(512)
    /** 学习率（字符串，允许 1e-4 这种写法） */
    var learningRate by mutableStateOf("1e-4")
    /** sgd / adamw，llama-finetune 的 -opt */
    var optimizer by mutableStateOf("sgd")
    var seed by mutableStateOf(42)
    /** 0 = 按 CPU 核数自动 */
    var threads by mutableStateOf(0)
    /** 每段语料的字符数 */
    var chunkChars by mutableStateOf(600)
    /** 每个来源最多取几段，防止单个网页把语料撑爆 */
    var chunksPerPage by mutableStateOf(20)
    /** 自定义训练器与量化器路径（平台未内置时填） */
    var trainerPath by mutableStateOf("")
    var quantizerPath by mutableStateOf("")

    private val file: File get() = File(Engine.root, "train-params.json")

    fun load() {
        runCatching {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            epochs = o.optInt("epochs", epochs).coerceIn(1, 20)
            ctxSize = o.optInt("ctx_size", ctxSize).coerceIn(128, 4096)
            learningRate = o.optString("learning_rate", learningRate)
            optimizer = o.optString("optimizer", optimizer)
            seed = o.optInt("seed", seed)
            threads = o.optInt("threads", threads).coerceIn(0, 256)
            chunkChars = o.optInt("chunk_chars", chunkChars).coerceIn(200, 2000)
            chunksPerPage = o.optInt("chunks_per_page", chunksPerPage).coerceIn(1, 200)
            trainerPath = o.optString("trainer_path", trainerPath)
            quantizerPath = o.optString("quantizer_path", quantizerPath)
        }.onFailure { Engine.appLog("E", "读取训练参数失败：${it.message}") }
    }

    fun save() {
        val o = JSONObject()
            .put("epochs", epochs)
            .put("ctx_size", ctxSize)
            .put("learning_rate", learningRate)
            .put("optimizer", optimizer)
            .put("seed", seed)
            .put("threads", threads)
            .put("chunk_chars", chunkChars)
            .put("chunks_per_page", chunksPerPage)
            .put("trainer_path", trainerPath)
            .put("quantizer_path", quantizerPath)
        runCatching { file.writeText(o.toString()) }
    }

    fun reset() {
        epochs = 1
        ctxSize = 512
        learningRate = "1e-4"
        optimizer = "sgd"
        seed = 42
        threads = 0
        chunkChars = 600
        chunksPerPage = 20
        save()
    }

    /** 训练线程数：0 表示按 CPU 核数 */
    fun threadCount(): Int = if (threads > 0) threads else MultiServer.defaultThreads()

    fun summary(): String =
        "$epochs 轮 · ctx $ctxSize · $optimizer · lr $learningRate · seed $seed · ${threadCount()} 线程"
}

/** 一次训练的进度：由训练器输出解析而来 */
data class TrainProgress(
    /** 已完成轮数（0 表示第一轮进行中） */
    val epoch: Int = 0,
    /** 当前轮内的进度 0~1 */
    val frac: Float = 0f,
    val loss: Double? = null,
    /** 总进度 0~100 */
    val percent: Float = 0f,
)

/** 解析 llama-finetune 的输出（`data=12/100`、`loss=1.234`），纯函数，方便测试 */
object TrainLog {

    private val dataRe = Regex("""data=(\d+)/(\d+)""")
    private val lossRe = Regex("""loss=([\d.]+)""")

    /**
     * 返回新的进度；这行没有新信息就返回 null。
     * 进度回卷（本轮 data 变小）说明进入了下一轮。
     */
    fun parse(line: String, prev: TrainProgress, epochs: Int): TrainProgress? {
        val loss = lossRe.find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val m = dataRe.find(line)
        if (m == null) {
            return if (loss != null && loss != prev.loss) prev.copy(loss = loss) else null
        }
        val cur = m.groupValues[1].toFloatOrNull() ?: return null
        val max = m.groupValues[2].toFloatOrNull() ?: return null
        val frac = if (max > 0f) (cur / max).coerceIn(0f, 1f) else 0f
        val epoch = if (frac + 0.02f < prev.frac) prev.epoch + 1 else prev.epoch
        val done = ((epoch + frac) / epochs.coerceAtLeast(1)).coerceIn(0f, 1f)
        return TrainProgress(epoch = epoch, frac = frac, loss = loss ?: prev.loss, percent = done * 100f)
    }
}

/**
 * 训练器/量化器的定位与调用。
 *
 * - 查找顺序：参数里填的路径 → `bin/` → `PATH`
 * - 各平台内置情况不同（Windows 包带 llama-finetune / llama-quantize，
 *   Linux 与 macOS 包不带），缺了就提示应该把二进制放到哪
 */
object Trainer {

    private var proc: Process? = null

    /** 训练进程是否在跑（界面据此禁用按钮） */
    var running by mutableStateOf(false)

    /** 是不是用户点了「停止」，用来把退出码说清楚 */
    var cancelled by mutableStateOf(false)

    /** 最近一次训练的日志文件 */
    var lastLog by mutableStateOf("")

    fun trainer(): File? = locate(TrainParams.trainerPath, "llama-finetune")

    fun quantizer(): File? = locate(TrainParams.quantizerPath, "llama-quantize")

    private fun locate(custom: String, name: String): File? {
        val c = custom.trim()
        if (c.isNotEmpty()) {
            val direct = File(c)
            if (direct.exists() && direct.isFile) return direct
            val inBin = Engine.bin(c)
            if (inBin.exists() && inBin.isFile) return inBin
        }
        val local = Engine.bin(name)
        if (local.exists() && local.isFile) return local
        val pathVar = System.getenv("PATH").orEmpty()
        if (pathVar.isBlank()) return null
        return pathVar.split(File.pathSeparator)
            .map { File(it.trim(), name) }
            .firstOrNull { it.exists() && it.canExecute() }
    }

    val trainerHint: String
        get() = "把 llama-finetune 放到 ${Engine.bin("llama-finetune").absolutePath}，" +
            "或在上方填绝对路径 / 加入 PATH"

    val quantizerHint: String
        get() = "把 llama-quantize 放到 ${Engine.bin("llama-quantize").absolutePath}，" +
            "或填绝对路径；也可以在「模型」页换一个 F32 基座，跳过转换"

    /** 基座能否直接训练：文件名标了 F32 才算，其余先转 F32 */
    fun isF32(base: File): Boolean = Engine.quantOf(base.name) == "F32"

    /** llama-finetune 的参数表（Windows 与 Linux 同名二进制，参数一致） */
    fun args(exe: File, base: File, corpus: File, out: File): List<String> = listOf(
        exe.absolutePath,
        "-m", base.absolutePath,
        "-f", corpus.absolutePath,
        "-o", out.absolutePath,
        "-c", TrainParams.ctxSize.toString(),
        "-b", TrainParams.ctxSize.toString(),
        "-ub", TrainParams.ctxSize.toString(),
        "-t", TrainParams.threadCount().toString(),
        "--epochs", TrainParams.epochs.toString(),
        "-opt", TrainParams.optimizer,
        "-lr", TrainParams.learningRate,
        "-val-split", "0.0",
        "--seed", TrainParams.seed.toString(),
    )

    /** 跑一次训练，日志逐行回调，进度按输出解析；返回退出码 */
    fun run(
        base: File,
        corpus: File,
        out: File,
        onLog: (String) -> Unit,
        onProgress: (TrainProgress) -> Unit,
    ): Int {
        val exe = trainer()
        if (exe == null) {
            onLog("找不到训练器 · $trainerHint")
            return -1
        }
        out.parentFile?.mkdirs()
        val args = args(exe, base, corpus, out)
        onLog("执行：${args.joinToString(" ")}")
        val log = File(Engine.logsDir, "finetune-${System.currentTimeMillis()}.log")
        lastLog = log.absolutePath
        var prev = TrainProgress()
        running = true
        cancelled = false
        try {
            val p = ProcessBuilder(args).directory(Engine.root).redirectErrorStream(true).start()
            proc = p
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    onLog(line)
                    runCatching { log.appendText(line + "\n") }
                    val next = TrainLog.parse(line, prev, TrainParams.epochs.coerceAtLeast(1))
                    if (next != null) {
                        prev = next
                        onProgress(next)
                    }
                }
            }
            return p.waitFor()
        } catch (e: Exception) {
            onLog("训练进程异常：${e.message}")
            return -1
        } finally {
            proc = null
            running = false
        }
    }

    /** 把量化基座转成 F32 可训练权重；返回是否成功 */
    fun toF32(base: File, out: File, onLog: (String) -> Unit): Boolean {
        val exe = quantizer()
        if (exe == null) {
            onLog("找不到量化器 · $quantizerHint")
            return false
        }
        out.parentFile?.mkdirs()
        val args = listOf(
            exe.absolutePath,
            "--allow-requantize",
            "--max-buffer-size", "256",
            base.absolutePath,
            out.absolutePath,
            "F32",
            TrainParams.threadCount().toString(),
        )
        onLog("执行：${args.joinToString(" ")}")
        return try {
            val p = ProcessBuilder(args).directory(Engine.root).redirectErrorStream(true).start()
            proc = p
            p.inputStream.bufferedReader().useLines { lines -> lines.forEach { onLog(it) } }
            val code = p.waitFor()
            val ok = code == 0 && out.exists() && out.length() > 0
            onLog(if (ok) "已生成 F32 训练权重：${out.name}" else "F32 转换失败（退出码 $code）")
            ok
        } catch (e: Exception) {
            onLog("F32 转换异常：${e.message}")
            false
        } finally {
            proc = null
        }
    }

    /** 取消训练：直接杀掉子进程 */
    fun stop() {
        cancelled = true
        runCatching { proc?.destroy() }
        proc = null
        running = false
    }
}
