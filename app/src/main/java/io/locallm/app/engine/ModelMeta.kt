package io.locallm.app.engine

/**
 * 从文件名推出来的模型元信息：量化方式、参数量、体积。
 * 只做字符串规则，不读文件头，界面列表里够用；文件头里的准信息由 GgufMeta 补。
 */
object ModelMeta {

    /** Q4_K_M / Q8_0 / F16 / BF16 …（取文件名里第一段像量化的词） */
    private val quantRe = Regex(
        """(?i)(?:^|[-_.])((?:i?q\d+(?:_[a-z0-9]+)+)|f16|f32|bf16)(?=[-_.]|$)""",
    )

    /** 0.5B / 7B / 1.5B：取文件名里最后一处「数字+b」 */
    private val paramsRe = Regex("""(?i)(\d+(?:\.\d+)?)b(?![a-z0-9])""")

    fun quant(name: String): String = quantRe.find(name)?.groupValues?.get(1)?.uppercase() ?: ""

    fun params(name: String): String =
        paramsRe.findAll(name).lastOrNull()?.groupValues?.get(1)?.let { "${it}B" } ?: ""

    fun sizeLabel(bytes: Long): String {
        val mb = bytes / 1048576.0
        return if (mb >= 1024) String.format("%.2f GB", mb / 1024) else String.format("%.0f MB", mb)
    }

    /** 只有 F32 全精度权重能直接微调，量化模型只能推理 */
    fun trainable(name: String): Boolean = quant(name) == "F32"

    /** 文件头的量化标签与文件名冲突时以文件头为准 */
    fun quantLabel(name: String, meta: GgufMeta?): String {
        val fromHeader = meta?.quantLabel.orEmpty()
        return if (fromHeader.isNotBlank() && fromHeader != "T-1") fromHeader else quant(name)
    }
}
