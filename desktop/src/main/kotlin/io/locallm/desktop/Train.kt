package io.locallm.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/**
 * 桌面端训练参数：写 `<root>/train-params.json`，重启后还在。
 * 与 Android 的 TrainParams 对齐（llama-finetune 全参微调），平台没内置训练器时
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

    fun summary(): String = options().summary()

    /** 当前界面上这套参数，交给 Trainer / TrainJob 用 */
    fun options(): TrainOptions = TrainOptions(
        epochs = epochs,
        ctxSize = ctxSize,
        learningRate = learningRate,
        optimizer = optimizer,
        seed = seed,
        threads = threads,
        chunkChars = chunkChars,
        chunksPerPage = chunksPerPage,
    )
}

/**
 * 一次训练的完整参数快照：
 * 界面用 [TrainParams] 里的值，`/v1/train` 接口可以按请求覆盖（不写回界面参数）。
 */
data class TrainOptions(
    val epochs: Int = 1,
    val ctxSize: Int = 512,
    val learningRate: String = "1e-4",
    val optimizer: String = "sgd",
    val seed: Int = 42,
    val threads: Int = 0,
    val chunkChars: Int = 600,
    val chunksPerPage: Int = 20,
) {

    fun threadCount(): Int = if (threads > 0) threads else MultiServer.defaultThreads()

    /** 把越界值收回来，接口传什么都不会把训练器参数写坏 */
    fun clamped(): TrainOptions = copy(
        epochs = epochs.coerceIn(1, 20),
        ctxSize = ctxSize.coerceIn(128, 4096),
        learningRate = if (learningRate.matches(Regex("-?[0-9.eE+-]+"))) learningRate else "1e-4",
        optimizer = if (optimizer.lowercase() in setOf("sgd", "adamw")) optimizer.lowercase() else "sgd",
        seed = seed.coerceIn(-1, 1_000_000),
        threads = threads.coerceIn(0, 256),
        chunkChars = chunkChars.coerceIn(200, 2000),
        chunksPerPage = chunksPerPage.coerceIn(1, 200),
    )

    fun summary(): String =
        "$epochs 轮 · ctx $ctxSize · $optimizer · lr $learningRate · seed $seed · ${threadCount()} 线程"

    fun toJson(): JSONObject = JSONObject()
        .put("epochs", epochs)
        .put("ctx", ctxSize)
        .put("lr", learningRate)
        .put("optimizer", optimizer)
        .put("seed", seed)
        .put("threads", threads)
        .put("chunk_chars", chunkChars)
        .put("chunks_per_page", chunksPerPage)
        .put("thread_count", threadCount())

    companion object {

        /** 请求体里的参数覆盖到默认值上；没写的字段保持默认 */
        fun fromJson(body: JSONObject, base: TrainOptions = TrainParams.options()): TrainOptions = base.copy(
            epochs = body.optInt("epochs", base.epochs),
            ctxSize = body.optInt("ctx", body.optInt("ctx_size", base.ctxSize)),
            learningRate = body.optString("lr", body.optString("learning_rate", base.learningRate)),
            optimizer = body.optString("optimizer", base.optimizer),
            seed = body.optInt("seed", base.seed),
            threads = body.optInt("threads", base.threads),
            chunkChars = body.optInt("chunk_chars", base.chunkChars),
            chunksPerPage = body.optInt("chunks_per_page", base.chunksPerPage),
        ).clamped()
    }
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
    private val lossRe = Regex("""loss=([\d.eE+-]+)""")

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
    fun args(exe: File, base: File, corpus: File, out: File, opts: TrainOptions): List<String> = listOf(
        exe.absolutePath,
        "-m", base.absolutePath,
        "-f", corpus.absolutePath,
        "-o", out.absolutePath,
        "-c", opts.ctxSize.toString(),
        "-b", opts.ctxSize.toString(),
        "-ub", opts.ctxSize.toString(),
        "-t", opts.threadCount().toString(),
        "--epochs", opts.epochs.toString(),
        "-opt", opts.optimizer,
        "-lr", opts.learningRate,
        "-val-split", "0.0",
        "--seed", opts.seed.toString(),
    )

    /** 跑一次训练，日志逐行回调，进度按输出解析；返回退出码 */
    fun run(
        base: File,
        corpus: File,
        out: File,
        opts: TrainOptions,
        onLog: (String) -> Unit,
        onProgress: (TrainProgress) -> Unit,
    ): Int {
        val exe = trainer()
        if (exe == null) {
            onLog("找不到训练器 · $trainerHint")
            return -1
        }
        out.parentFile?.mkdirs()
        val args = args(exe, base, corpus, out, opts)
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
                    val next = TrainLog.parse(line, prev, opts.epochs.coerceAtLeast(1))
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
    fun toF32(base: File, out: File, threads: Int, onLog: (String) -> Unit): Boolean {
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
            threads.toString(),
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

/**
 * 一次训练任务：界面（训练页）与 `/v1/train` 接口共用同一份流水线。
 *
 * 本地文件 / 链接 / 直接粘贴的文本 → 清洗切段 → 语料太少直接报错 →
 * (量化基座先转 F32) → llama-finetune 全参微调 → 产出 `trained-*.gguf`。
 */
object TrainJob {

    const val IDLE = "idle"
    const val PREPARE = "prepare"
    const val DATASET = "dataset"
    const val TRAINING = "training"
    const val DONE = "done"
    const val ERROR = "error"
    const val CANCELLED = "cancelled"

    var running by mutableStateOf(false)
        private set
    var stage by mutableStateOf(IDLE)
        private set
    var message by mutableStateOf("")
        private set
    var log by mutableStateOf("")
        private set
    var progress by mutableStateOf(TrainProgress())
        private set
    /** 最后一次失败的原因（成功时是 null）；不叫 error，避免和 Kotlin 的 error() 撞名 */
    var failure by mutableStateOf<String?>(null)
        private set
    var output by mutableStateOf<String?>(null)
        private set
    var pages by mutableStateOf(0)
        private set
    var chars by mutableStateOf(0)
        private set
    var options by mutableStateOf(TrainOptions())
        private set

    private var worker: Thread? = null

    /** 启动一次训练；返回 false 表示已有训练在跑（接口回 409） */
    fun start(
        base: File,
        files: List<File>,
        urls: List<String>,
        text: String,
        opts: TrainOptions = TrainParams.options(),
    ): Boolean {
        if (running) return false
        val o = opts.clamped()
        options = o
        running = true
        stage = PREPARE
        failure = null
        output = null
        pages = 0
        chars = 0
        progress = TrainProgress()
        log = ""
        message = "准备中…"
        worker = Thread({ pipeline(base, files, urls, text, o) }, "train-job").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        Trainer.stop()
    }

    /** 界面预检失败时把原因写进日志框（不启动任务） */
    fun note(line: String) {
        log = (log + line + "\n").takeLast(8000)
    }

    private fun pipeline(base: File, files: List<File>, urls: List<String>, text: String, opts: TrainOptions) {
        val started = System.currentTimeMillis()
        fun say(line: String) {
            log = (log + line + "\n").takeLast(8000)
        }
        runCatching {
            say("基座：${base.name}（${Engine.sizeLabel(base.length())}）")
            say("参数：${opts.summary()}")
            // 1. 训练必须是 F32 权重，不是就先转
            val trainable = if (Trainer.isF32(base)) {
                say("基座已是 F32，直接训练")
                base
            } else {
                val f32 = File(Engine.root, "cache/${base.nameWithoutExtension}-f32.gguf")
                if (f32.exists() && f32.length() > base.length() / 2) {
                    say("复用已转换的 F32 权重：${f32.name}")
                    f32
                } else {
                    f32.delete()
                    message = "转换为 F32 可训练权重…"
                    say("基座不是 F32，先转成可训练权重…")
                    if (!Trainer.toF32(base, f32, opts.threadCount()) { say(it) }) {
                        error("F32 转换失败：指定 llama-quantize，或换一个 F32 基座")
                    }
                    f32
                }
            }
            // 2. 收集语料：本地文件 → 链接 → 粘贴文本
            stage = DATASET
            message = "收集语料…"
            val sources = ArrayList<Corpus.Source>()
            sources.addAll(Corpus.readFiles(files) { say(it) })
            if (urls.isNotEmpty()) sources.addAll(Corpus.crawl(urls) { say(it) })
            if (text.length >= 40) {
                sources.add(Corpus.Source("粘贴文本", text))
                say("粘贴文本 ${text.length} 字符")
            }
            if (sources.isEmpty()) error("没有可用的语料来源：加本地文件、链接，或粘贴一段正文")
            pages = sources.size
            val corpus = Corpus.build(sources, opts.chunkChars, opts.chunksPerPage)
            chars = corpus.chars
            say("语料 ${corpus.chars} 字符 / ${corpus.chunks} 段 → ${corpus.file.name}")
            // 3. 训练
            stage = TRAINING
            message = "训练中…"
            val out = File(Engine.modelsDir, "trained-${System.currentTimeMillis()}.gguf")
            val code = Trainer.run(
                trainable,
                corpus.file,
                out,
                opts,
                onLog = { say(it) },
                onProgress = { pr ->
                    progress = pr
                    message = "训练中：epoch ${pr.epoch + 1}/${opts.epochs}"
                },
            )
            if (Trainer.cancelled) {
                stage = CANCELLED
                message = "已停止（原基座未改动）"
                say("已停止（原基座未改动）")
                return@runCatching
            }
            if (code != 0) error("训练进程退出码 $code（日志：${Trainer.lastLog}）")
            if (!out.exists() || out.length() == 0L) error("没有生成模型文件")
            val secs = (System.currentTimeMillis() - started) / 1000
            progress = progress.copy(epoch = opts.epochs, frac = 1f, percent = 100f)
            output = out.absolutePath
            stage = DONE
            message = "训练完成：${out.name}"
            say("训练完成：${out.name}（${Engine.sizeLabel(out.length())}，用时 ${secs}s）")
            say("已加入模型列表，到「服务」页添加并启动即可")
        }.onFailure { e ->
            failure = e.message
            stage = ERROR
            message = "失败：${e.message}"
            log += "\n失败：${e.message}"
        }
        running = false
        worker = null
    }

    /** 训练状态的 JSON：与 Android 端字段一致，远程客户端只认这一份 */
    fun statusJson(): JSONObject = JSONObject()
        .put("object", "train.status")
        .put("stage", stage)
        .put("busy", running)
        .put("progress", progress.percent.roundToInt())
        .put("message", message)
        .put("loss", progress.loss ?: JSONObject.NULL)
        .put("pages", pages)
        .put("chars", chars)
        .put("output", output ?: JSONObject.NULL)
        .put("error", failure ?: JSONObject.NULL)
        .put("options", options.toJson())
        .put("log", log)
}
