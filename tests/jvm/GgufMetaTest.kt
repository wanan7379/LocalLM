import io.locallm.app.engine.GgufMeta
import io.locallm.app.engine.ModelMeta
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Android 端 GGUF 头部解析的测试（纯 JVM 逻辑，不依赖 Android 框架）。
 *
 * 训练页靠它判断“这个模型能不能直接微调”（只有 F32 权重能反向传播），
 * 解析错了会让人对着量化模型白等一场，所以这里把 GGUF 文件的字节直接拼出来验。
 */

private var passed = 0
private val failures = mutableListOf<String>()

private fun check(name: String, ok: Boolean, detail: String = "") {
    if (ok) {
        passed++
        println("  \u001B[1;32m✔\u001B[0m $name")
    } else {
        failures.add(if (detail.isEmpty()) name else "$name | $detail")
        println("  \u001B[1;31m✘\u001B[0m $name" + if (detail.isEmpty()) "" else "\n      $detail")
    }
}

private class W {
    val out = ByteArrayOutputStream()
    val buf: ByteBuffer = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)

    fun str(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        buf.putLong(b.size.toLong())
        buf.put(b)
    }

    fun bytes(): ByteArray = buf.flip().let {
        val a = ByteArray(buf.remaining())
        buf.get(a)
        a
    }
}

/** 拼一个最小 GGUF：一个张量、可选的 architecture / file_type 键值 */
private fun gguf(arch: String?, fileType: Int?, dims: List<Long> = listOf(4, 4)): ByteArray {
    val w = W()
    val kvCount = (if (arch != null) 1 else 0) + (if (fileType != null) 1 else 0)
    w.buf.putInt(0x46554747)   // "GGUF"
    w.buf.putInt(3)            // version
    w.buf.putLong(1)           // tensor 数量
    w.buf.putLong(kvCount.toLong())
    if (arch != null) {
        w.str("general.architecture")
        w.buf.putInt(8)        // 类型：string
        w.str(arch)
    }
    if (fileType != null) {
        w.str("general.file_type")
        w.buf.putInt(4)        // 类型：uint32
        w.buf.putInt(fileType)
    }
    w.str("token_embd.weight")
    w.buf.putInt(dims.size)
    dims.forEach { w.buf.putLong(it) }
    w.buf.putInt(0)            // 张量类型
    w.buf.putLong(0)           // 数据偏移
    return w.bytes()
}

private fun writeFile(bytes: ByteArray): File {
    val f = File.createTempFile("gguf-test-", ".gguf")
    f.writeBytes(bytes)
    f.deleteOnExit()
    return f
}

fun main() {
    println("== GGUF 头部解析")
    val q4 = GgufMeta.read(writeFile(gguf("qwen2", 15)))
    check("识别 architecture", q4?.architecture == "qwen2", "${q4?.architecture}")
    check("识别 file_type", q4?.fileType == 15, "${q4?.fileType}")
    check("给出量化标签", q4?.quantLabel == "Q4_K_M", "${q4?.quantLabel}")
    check("量化模型不是 F32（不能直接训练）", q4?.isF32 == false)
    check("参数量 = 各维乘积", q4?.params == 16L, "${q4?.params}")

    val f32 = GgufMeta.read(writeFile(gguf("llama", 0)))
    check("F32 模型标记可训练", f32?.isF32 == true)
    check("F32 标签正确", f32?.quantLabel == "F32", "${f32?.quantLabel}")

    val noType = GgufMeta.read(writeFile(gguf("qwen2", null)))
    check("缺 file_type 时不崩溃", noType != null, "解析失败")
    check("缺 file_type 时按体积估算", noType != null && noType.fileType >= 0, "${noType?.fileType}")

    val bad = writeFile("not a gguf at all".toByteArray())
    check("非 GGUF 文件返回 null", GgufMeta.read(bad) == null)

    println("== 参数展示")
    check("十亿级参数显示 B", GgufMeta("x", 15, 1_500_000_000L).paramLabel == "1.50B",
        GgufMeta("x", 15, 1_500_000_000L).paramLabel)
    check("百万级参数显示 M", GgufMeta("x", 15, 7_000_000L).paramLabel == "7M",
        GgufMeta("x", 15, 7_000_000L).paramLabel)
    check("未知量化类型有兜底", GgufMeta("x", 99, 1L).quantLabel == "T99",
        GgufMeta("x", 99, 1L).quantLabel)

    println("== 模型元信息（从文件名推）")
    check("识别量化 Q4_K_M",
        ModelMeta.quant("qwen2.5-0.5b-instruct-q4_k_m.gguf") == "Q4_K_M",
        ModelMeta.quant("qwen2.5-0.5b-instruct-q4_k_m.gguf"))
    check("识别量化 Q8_0", ModelMeta.quant("llama-3-8b-q8_0.gguf") == "Q8_0",
        ModelMeta.quant("llama-3-8b-q8_0.gguf"))
    check("识别 F32", ModelMeta.quant("foo-f32.gguf") == "F32", ModelMeta.quant("foo-f32.gguf"))
    check("没有量化时为空", ModelMeta.quant("smollm2-360m.gguf") == "",
        ModelMeta.quant("smollm2-360m.gguf"))
    check("识别参数量", ModelMeta.params("qwen2.5-0.5b-instruct-q4_k_m.gguf") == "0.5B",
        ModelMeta.params("qwen2.5-0.5b-instruct-q4_k_m.gguf"))
    check("多段数字取最后一个", ModelMeta.params("llama-3.2-1b-instruct.gguf") == "1B",
        ModelMeta.params("llama-3.2-1b-instruct.gguf"))
    check("没有参数量时为空", ModelMeta.params("ggml-tiny.bin") == "",
        ModelMeta.params("ggml-tiny.bin"))
    check("体积显示 MB", ModelMeta.sizeLabel(500L * 1024 * 1024) == "500 MB",
        ModelMeta.sizeLabel(500L * 1024 * 1024))
    check("体积显示 GB", ModelMeta.sizeLabel(3L * 1024 * 1024 * 1024).endsWith("GB"),
        ModelMeta.sizeLabel(3L * 1024 * 1024 * 1024))
    check("F32 可训练", ModelMeta.trainable("foo-f32.gguf"))
    check("量化模型不可训练", !ModelMeta.trainable("foo-q4_k_m.gguf"))
    check("文件头量化优先", ModelMeta.quantLabel("foo-q4_k_m.gguf", GgufMeta("x", 7, 1L)) == "Q8_0",
        ModelMeta.quantLabel("foo-q4_k_m.gguf", GgufMeta("x", 7, 1L)))
    check("没有文件头时退回文件名", ModelMeta.quantLabel("foo-q4_k_m.gguf", null) == "Q4_K_M",
        ModelMeta.quantLabel("foo-q4_k_m.gguf", null))

    println()
    println("Android GGUF 解析：$passed 通过，${failures.size} 失败")
    failures.forEach { println("  失败：$it") }
    if (failures.isNotEmpty()) System.exit(1)
}
