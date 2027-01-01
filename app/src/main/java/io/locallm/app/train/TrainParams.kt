package io.locallm.app.train

import io.locallm.app.App
import io.locallm.app.engine.ServerManager

/**
 * 一次训练的完整参数快照。
 * 界面用 [TrainParams] 里存的值，`/v1/train` 接口可以按请求覆盖，
 * 字段含义与桌面端 `TrainParams` 一一对应（llama-finetune 的 -opt / -lr / --seed 等）。
 */
data class TrainOptions(
    /** 训练轮数 */
    val epochs: Int = 1,
    /** 训练上下文长度，同时用于 -c / -b / -ub */
    val ctxSize: Int = 512,
    /** 学习率，允许 1e-4 这种写法 */
    val learningRate: String = "1e-4",
    /** sgd / adamw */
    val optimizer: String = "sgd",
    val seed: Int = 42,
    /** 0 = 按 CPU 核数自动 */
    val threads: Int = 0,
    /** 每段语料的字符数 */
    val chunkChars: Int = 600,
    /** 每个来源最多取几段 */
    val chunksPerPage: Int = 20,
) {

    /** 训练线程数：0 表示按 CPU 核数 */
    fun threadCount(): Int = if (threads > 0) threads else ServerManager.defaultThreads()

    /** 把越界值收回来，接口传什么都不会把训练器参数写坏 */
    fun clamped(): TrainOptions = copy(
        epochs = epochs.coerceIn(1, 20),
        ctxSize = ctxSize.coerceIn(128, 4096),
        learningRate = if (learningRate.matches(Regex("-?[0-9.eE+-]+"))) learningRate else "1e-4",
        optimizer = if (optimizer.lowercase() in setOf("sgd", "adamw")) optimizer.lowercase() else "sgd",
        seed = seed.coerceIn(-1, 1_000_000),
        threads = threads.coerceIn(0, 64),
        chunkChars = chunkChars.coerceIn(200, 2000),
        chunksPerPage = chunksPerPage.coerceIn(1, 200),
    )

    fun summary(): String =
        "$epochs 轮 · ctx $ctxSize · $optimizer · lr $learningRate · seed $seed · ${threadCount()} 线程"
}

/**
 * 训练参数持久化：存在 SharedPreferences，重启后还在。
 * 与桌面端 `train-params.json` 同义，只是存储介质不同。
 */
object TrainParams {

    private const val PREF = "train"

    private fun p() = App.ctx.getSharedPreferences(PREF, 0)

    fun epochs(): Int = p().getInt("epochs", 1).coerceIn(1, 20)

    fun setEpochs(v: Int) = p().edit().putInt("epochs", v.coerceIn(1, 20)).apply()

    fun ctxSize(): Int = p().getInt("ctx_size", 512).coerceIn(128, 4096)

    fun setCtxSize(v: Int) = p().edit().putInt("ctx_size", v.coerceIn(128, 4096)).apply()

    fun learningRate(): String = p().getString("learning_rate", "1e-4")?.ifBlank { "1e-4" } ?: "1e-4"

    fun setLearningRate(v: String) = p().edit().putString("learning_rate", v.trim()).apply()

    fun optimizer(): String = p().getString("optimizer", "sgd") ?: "sgd"

    fun setOptimizer(v: String) = p().edit().putString("optimizer", v).apply()

    fun seed(): Int = p().getInt("seed", 42)

    fun setSeed(v: Int) = p().edit().putInt("seed", v.coerceIn(-1, 1_000_000)).apply()

    fun threads(): Int = p().getInt("threads", 0).coerceIn(0, 64)

    fun setThreads(v: Int) = p().edit().putInt("threads", v.coerceIn(0, 64)).apply()

    fun chunkChars(): Int = p().getInt("chunk_chars", 600).coerceIn(200, 2000)

    fun setChunkChars(v: Int) = p().edit().putInt("chunk_chars", v.coerceIn(200, 2000)).apply()

    fun chunksPerPage(): Int = p().getInt("chunks_per_page", 20).coerceIn(1, 200)

    fun setChunksPerPage(v: Int) = p().edit().putInt("chunks_per_page", v.coerceIn(1, 200)).apply()

    fun reset() {
        p().edit()
            .putInt("epochs", 1)
            .putInt("ctx_size", 512)
            .putString("learning_rate", "1e-4")
            .putString("optimizer", "sgd")
            .putInt("seed", 42)
            .putInt("threads", 0)
            .putInt("chunk_chars", 600)
            .putInt("chunks_per_page", 20)
            .apply()
    }

    /** 当前界面上这套参数 */
    fun options(): TrainOptions = TrainOptions(
        epochs = epochs(),
        ctxSize = ctxSize(),
        learningRate = learningRate(),
        optimizer = optimizer(),
        seed = seed(),
        threads = threads(),
        chunkChars = chunkChars(),
        chunksPerPage = chunksPerPage(),
    )

    fun summary(): String = options().summary()
}
