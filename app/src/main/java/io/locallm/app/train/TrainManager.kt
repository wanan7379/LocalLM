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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 训练流水线：
 *   URL 抓取 -> 清洗分块 -> 生成训练语料 -> (必要时转 F32) -> llama-finetune 全参微调 -> 产出新 gguf
 *
 * 注意：llama.cpp 的反向传播只发生在 F32 权重上，
 * 因此量化模型会先用 llama-quantize --outtype F32 还原成 F32 再训练。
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
    ) {
        val busy: Boolean
            get() = stage == Stage.PREPARE || stage == Stage.CRAWL ||
                stage == Stage.DATASET || stage == Stage.TRAINING
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val trainer = ProcRunner("llama-finetune")
    private val quantizer = ProcRunner("llama-quantize")

    fun start(
        base: File,
        urls: List<String>,
        epochs: Int = 1,
        ctxSize: Int = 512,
        chunkChars: Int = 800,
    ) {
        if (_state.value.busy) return
        job = scope.launch {
            try {
                runPipeline(base, urls, epochs, ctxSize, chunkChars)
            } catch (e: Exception) {
                push(Stage.ERROR, _state.value.progress, "训练失败：${e.message}")
            }
        }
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
        epochs: Int,
        ctxSize: Int,
        chunkChars: Int,
    ) {
        _state.value = State(Stage.PREPARE, 0f, "检查基座模型…")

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
                    ServerManager.defaultThreads().toString(),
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

        // 2. 抓取 URL
        val pages = ArrayList<Page>()
        urls.forEachIndexed { i, url ->
            push(Stage.CRAWL, 6f + 38f * i / urls.size, "抓取 ${i + 1}/${urls.size}：$url")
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
        if (pages.isEmpty()) error("没有抓取到有效内容，请检查链接")
        push(Stage.CRAWL, 44f, "抓取完成，共 ${pages.size} 个页面")

        // 3. 生成数据集
        push(Stage.DATASET, 45f, "生成训练语料…")
        val dataset = UrlCrawler.buildDataset(pages, chunkChars)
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
        val threads = ServerManager.defaultThreads()
        val args = listOf(
            "-m", trainBase.absolutePath,
            "-f", dsFile.absolutePath,
            "-o", outFile.absolutePath,
            "-c", ctxSize.toString(),
            "-b", ctxSize.toString(),
            "-ub", ctxSize.toString(),
            "-t", threads.toString(),
            "--epochs", epochs.toString(),
            "-opt", "sgd",
            "-lr", "1e-4",
            "-val-split", "0.0",
            "--seed", "42",
        )
        log("开始训练：ctx=$ctxSize epochs=$epochs threads=$threads")

        val started = System.currentTimeMillis()
        var epochDone = 0
        var frac = 0f
        val dataRe = Regex("""data=(\d+)/(\d+)""")
        val lossRe = Regex("""loss=([\d.]+)""")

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
                val done = (epochDone + f) / epochs
                val lossMatch = lossRe.find(line)
                val loss = lossMatch?.groupValues?.get(1)?.toDoubleOrNull()
                _state.value = _state.value.copy(
                    stage = Stage.TRAINING,
                    progress = 49f + 50f * done.coerceIn(0f, 1f),
                    message = "训练中：epoch ${epochDone + 1}/$epochs",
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
}
