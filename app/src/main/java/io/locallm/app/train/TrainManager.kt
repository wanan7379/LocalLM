package io.locallm.app.train

import io.locallm.app.App
import io.locallm.app.crawl.Page
import io.locallm.app.crawl.UrlCrawler
import io.locallm.app.engine.GgufMeta
import io.locallm.app.engine.ModelStore
import io.locallm.app.engine.NativeBin
import io.locallm.app.engine.ProcRunner
import io.locallm.app.engine.ServerManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 训练流水线：
 *   本地文件 / 链接 / 直接粘贴的文本 -> 清洗分块 -> 生成训练语料 ->
 *   (必要时转 F32) -> llama-finetune 全参微调 -> 产出新 gguf
 *
 * 注意：llama.cpp 的反向传播只发生在 F32 权重上，
 * 因此量化模型会先用 llama-quantize --outtype F32 还原成 F32 再训练。
 *
 * 参数与桌面端 `TrainParams` / `Trainer` 同义；同一份流水线同时供界面与
 * `/v1/train` 接口使用，所以远程客户端（iOS / 鸿蒙）也能驱动端上训练。
 */
object TrainManager {

    enum class Stage { IDLE, PREPARE, CRAWL, DATASET, TRAINING, DONE, ERROR, CANCELLED }

    data class State(
        val stage: Stage = Stage.IDLE,
        val progress: Float = 0f,
        val message: String = "",
        val log: String = "",
        val loss: Double? = null,
        val pages: Int = 0,
        val chars: Int = 0,
        val output: String? = null,
        val options: TrainOptions = TrainOptions(),
    ) {
        val busy: Boolean
            get() = stage == Stage.PREPARE || stage == Stage.CRAWL ||
                stage == Stage.DATASET || stage == Stage.TRAINING
    }

    private val _state = MutableStateFlow(State(options = TrainParams.options()))
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val trainer = ProcRunner("llama-finetune")
    private val quantizer = ProcRunner("llama-quantize")

    /** 本地语料目录：导入的文本文件放这里，`/v1/train` 的 files 也可以只写文件名 */
    fun corpusDir(): File = File(App.ctx.filesDir, "datasets/upload").apply { mkdirs() }

    /**
     * 启动一次训练。返回 false 表示已有训练在跑（接口据此回 409）。
     * [files] 是本地文本文件，[text] 是直接粘贴的文本，二者与 [urls] 可以混用。
     */
    fun start(
        base: File,
        urls: List<String>,
        files: List<File> = emptyList(),
        text: String = "",
        options: TrainOptions = TrainParams.options(),
    ): Boolean {
        if (_state.value.busy) return false
        val opts = options.clamped()
        job = scope.launch {
            try {
                runPipeline(base, urls, files, text, opts)
            } catch (e: Exception) {
                push(Stage.ERROR, _state.value.progress, "训练失败：${e.message}")
            }
        }
        return true
    }

    fun cancel() {
        trainer.stop()
        quantizer.stop()
        job?.cancel()
        job = null
        push(Stage.CANCELLED, _state.value.progress, "已停止")
    }

    private suspend fun runPipeline(
        base: File,
        urls: List<String>,
        files: List<File>,
        text: String,
        options: TrainOptions,
    ) {
        _state.value = State(Stage.PREPARE, 0f, "检查基座模型…", options = options)

        // 1. 准备可训练的 F32 基座
        val meta = GgufMeta.read(base)
        val trainBase: File
        if (meta != null && meta.isF32) {
            trainBase = base
            log("基座模型为 F32，可直接训练")
            push(Stage.PREPARE, 4f, "基座模型可用")
        } else {
            push(Stage.PREPARE, 2f, "转换为 F32 可训练权重…")
            val f32 = File(ModelStore.cacheDir(), "${base.nameWithoutExtension}-f32.gguf")
            if (!f32.exists() || f32.length() < base.length() / 2) {
                f32.delete()
                val args = listOf(
                    "--allow-requantize",
                    "--max-buffer-size", "256",
                    base.absolutePath, f32.absolutePath, "F32",
                    options.threadCount().toString(),
                )
                val code = runToEnd(
                    quantizer,
                    NativeBin.quantize(),
                    args,
                    File(App.ctx.filesDir, "logs/quantize.log"),
                ) { line ->
                    log(line)
                    push(Stage.PREPARE, 4f, "转换为 F32…")
                }
                if (code != 0 || !f32.exists()) error("F32 转换失败（退出码 $code）")
            }
            trainBase = f32
            push(Stage.PREPARE, 6f, "已生成 F32 训练权重")
        }

        // 2. 收集语料来源：本地文件 → 链接 → 粘贴文本
        val pages = ArrayList<Page>()
        files.forEach { f ->
            runCatching {
                val body = UrlCrawler.readLocal(f)
                if (body.length < 40) {
                    log("跳过（内容过少 ${body.length} 字符）：${f.name}")
                } else {
                    pages.add(Page(f.absolutePath, f.nameWithoutExtension, body))
                    log("读取 ${body.length} 字符：${f.name}")
                }
            }.onFailure { log("读取失败 ${f.name}：${it.message}") }
        }
        if (text.length >= 40) {
            pages.add(Page("", "粘贴文本", text))
            log("粘贴文本 ${text.length} 字符")
        }

        urls.forEachIndexed { i, url ->
            push(Stage.CRAWL, 6f + 38f * i / urls.size.coerceAtLeast(1), "抓取 ${i + 1}/${urls.size}：$url")
            try {
                val p = UrlCrawler.fetch(url)
                if (p.text.length < 40) {
                    log("跳过（内容过少）：$url")
                } else {
                    pages.add(p)
                    log("已抓取 ${p.text.length} 字符：${p.title}")
                }
            } catch (e: Exception) {
                log("抓取失败 $url -> ${e.message}")
            }
        }
        if (pages.isEmpty()) error("没有可用的语料来源，请检查链接或文件")
        push(Stage.CRAWL, 44f, "语料来源就绪，共 ${pages.size} 个")

        // 3. 生成数据集
        push(Stage.DATASET, 45f, "生成训练语料…")
        val dataset = UrlCrawler.buildDataset(pages, options.chunkChars, options.chunksPerPage)
        if (dataset.length < 200) error("训练语料太少（${dataset.length} 字符）")
        val dsDir = File(App.ctx.filesDir, "datasets").apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dsFile = File(dsDir, "dataset-$ts.txt")
        dsFile.writeText(dataset, Charsets.UTF_8)
        _state.value = _state.value.copy(pages = pages.size, chars = dataset.length)
        log("语料已生成：${dsFile.name} (${dataset.length} 字符)")
        push(Stage.DATASET, 49f, "语料准备完成")

        // 4. 训练
        val outFile = File(ModelStore.dir(), "trained-$ts.gguf")
        val threads = options.threadCount()
        val args = listOf(
            "-m", trainBase.absolutePath,
            "-f", dsFile.absolutePath,
            "-o", outFile.absolutePath,
            "-c", options.ctxSize.toString(),
            "-b", options.ctxSize.toString(),
            "-ub", options.ctxSize.toString(),
            "-t", threads.toString(),
            "--epochs", options.epochs.toString(),
            "-opt", options.optimizer,
            "-lr", options.learningRate,
            "-val-split", "0.0",
            "--seed", options.seed.toString(),
        )
        log("开始训练：${options.summary()}")

        val started = System.currentTimeMillis()
        var epochDone = 0
        var frac = 0f
        val dataRe = Regex("""data=(\d+)/(\d+)""")
        val lossRe = Regex("""loss=([\d.eE+-]+)""")

        val code = runToEnd(
            trainer,
            NativeBin.finetune(),
            args,
            File(App.ctx.filesDir, "logs/finetune.log"),
        ) { line ->
            log(line)
            val m = dataRe.find(line)
            if (m != null) {
                val cur = m.groupValues[1].toFloat()
                val max = m.groupValues[2].toFloat()
                val f = if (max > 0) (cur / max).coerceIn(0f, 1f) else 0f
                if (f + 0.02f < frac) epochDone++          // 进度回卷 = 新的一轮
                frac = f
                val done = (epochDone + f) / options.epochs.coerceAtLeast(1)
                val lossMatch = lossRe.find(line)
                val loss = lossMatch?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it.isFinite() }
                _state.value = _state.value.copy(
                    stage = Stage.TRAINING,
                    progress = 49f + 50f * done.coerceIn(0f, 1f),
                    message = "训练中：epoch ${epochDone + 1}/${options.epochs}",
                    loss = loss ?: _state.value.loss,
                )
            }
        }

        if (code != 0) error("训练进程退出码 $code")
        if (!outFile.exists() || outFile.length() == 0L) error("未生成模型文件")

        val secs = (System.currentTimeMillis() - started) / 1000
        log("训练完成，用时 ${secs}s，产物 ${outFile.name} (${outFile.length() / 1024 / 1024} MB)")

        ModelStore.setActive(outFile)
        _state.value = _state.value.copy(
            stage = Stage.DONE,
            progress = 100f,
            message = "训练完成，已切换为当前模型",
            output = outFile.absolutePath,
        )
    }

    private suspend fun runToEnd(
        runner: ProcRunner,
        bin: File,
        args: List<String>,
        logFile: File,
        onLine: (String) -> Unit,
    ): Int {
        val done = CompletableDeferred<Int>()
        runner.start(bin, args, logFile, onLine = onLine, onExit = { done.complete(it) })
        return done.await()
    }

    private fun push(stage: Stage, progress: Float, message: String) {
        _state.value = _state.value.copy(stage = stage, progress = progress, message = message)
    }

    private fun log(line: String) {
        val next = _state.value.log + line + "\n"
        _state.value = _state.value.copy(log = if (next.length > 12_000) next.takeLast(12_000) else next)
    }

    // ---------------- 接口（/v1/train） ----------------

    /** 训练状态的 JSON：与桌面端字段一致，远程客户端只认这一份 */
    fun statusJson(): JSONObject {
        val s = _state.value
        return JSONObject()
            .put("object", "train.status")
            .put("stage", s.stage.name.lowercase())
            .put("busy", s.busy)
            .put("progress", s.progress.roundToInt())
            .put("message", s.message)
            .put("loss", s.loss ?: JSONObject.NULL)
            .put("pages", s.pages)
            .put("chars", s.chars)
            .put("output", s.output ?: JSONObject.NULL)
            .put("options", optionsJson(s.options))
            .put("log", s.log)
    }

    fun optionsJson(o: TrainOptions): JSONObject = JSONObject()
        .put("epochs", o.epochs)
        .put("ctx", o.ctxSize)
        .put("lr", o.learningRate)
        .put("optimizer", o.optimizer)
        .put("seed", o.seed)
        .put("threads", o.threads)
        .put("chunk_chars", o.chunkChars)
        .put("chunks_per_page", o.chunksPerPage)
        .put("thread_count", o.threadCount())

    /** 请求体里的参数覆盖到默认值上；没写的字段保持默认 */
    fun parseOptions(body: JSONObject, base: TrainOptions = TrainParams.options()): TrainOptions = base.copy(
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
