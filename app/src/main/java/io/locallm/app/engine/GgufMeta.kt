package io.locallm.app.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 极简 GGUF 头部解析：只读 architecture / file_type / 参数量，
 * 用于判断模型是否可以直接训练（只有 F32 权重的模型能参与反向传播）。
 */
data class GgufMeta(
    val architecture: String,
    val fileType: Int,
    val params: Long,
) {
    val isF32: Boolean get() = fileType == 0

    val quantLabel: String
        get() = when (fileType) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q8_0"
            8 -> "Q5_0"
            9 -> "Q5_1"
            10 -> "Q2_K"
            11 -> "Q3_K_S"
            12 -> "Q3_K_M"
            13 -> "Q3_K_L"
            14 -> "Q4_K_S"
            15 -> "Q4_K_M"
            16 -> "Q5_K_S"
            17 -> "Q5_K_M"
            18 -> "Q6_K"
            else -> "T$fileType"
        }

    val paramLabel: String
        get() = when {
            params >= 1_000_000_000L -> String.format("%.2fB", params / 1e9)
            params >= 1_000_000L -> String.format("%dM", params / 1_000_000)
            else -> params.toString()
        }

    companion object {
        private const val MAGIC = 0x46554747 // "GGUF"

        fun read(file: File): GgufMeta? = try {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(minOf(raf.length(), 64L * 1024 * 1024).toInt())
                raf.readFully(head)
                val buf = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                require(buf.int == MAGIC) { "not a gguf" }
                buf.int // version
                val nTensors = buf.long
                val nKv = buf.long

                var arch = ""
                var ftype = -1

                repeat(nKv.toInt()) {
                    val key = readString(buf)
                    when (val t = buf.int) {
                        8 -> {
                            val s = readString(buf)
                            if (key == "general.architecture") arch = s
                        }
                        9 -> {
                            val elemType = buf.int
                            val len = buf.long
                            if (elemType == 8) {
                                repeat(len.toInt()) { readString(buf) }
                            } else {
                                skip(buf, elemType, len)
                            }
                        }
                        in 0..12 -> {
                            val v = readScalar(buf, t)
                            if (key == "general.file_type") ftype = (v as Number).toInt()
                        }
                        else -> error("unknown kv type $t")
                    }
                }

                var params = 0L
                repeat(nTensors.toInt()) {
                    readString(buf)
                    val nDims = buf.int
                    var count = 1L
                    repeat(nDims) { count *= buf.long }
                    buf.int // type
                    buf.long // offset
                    params += count
                }

                val resolved = if (ftype >= 0) ftype else estimate(file, params)
                GgufMeta(arch, resolved, params)
            }
        } catch (_: Exception) {
            null
        }

        private fun estimate(file: File, params: Long): Int {
            if (params <= 0) return -1
            val bytesPerParam = file.length().toDouble() / params
            return when {
                bytesPerParam > 3.0 -> 0
                bytesPerParam > 1.5 -> 1
                bytesPerParam > 1.05 -> 7
                else -> 15
            }
        }

        private fun readString(buf: ByteBuffer): String {
            val len = buf.long.toInt()
            val b = ByteArray(len)
            buf.get(b)
            return String(b, Charsets.UTF_8)
        }

        private fun readScalar(buf: ByteBuffer, type: Int): Any = when (type) {
            0 -> buf.get().toInt() and 0xFF
            1 -> buf.get().toInt()
            2 -> buf.short.toInt() and 0xFFFF
            3 -> buf.short.toInt()
            4 -> buf.int
            5 -> buf.int
            6 -> buf.float
            7 -> buf.get().toInt() != 0
            10 -> buf.long
            11 -> buf.long
            12 -> buf.double
            else -> 0
        }

        private fun skip(buf: ByteBuffer, elemType: Int, len: Long) {
            val sizePer = when (elemType) {
                0, 1, 7 -> 1
                2, 3 -> 2
                4, 5, 6 -> 4
                10, 11, 12 -> 8
                8 -> {
                    repeat(len.toInt()) { readString(buf) }
                    return
                }
                else -> 1
            }
            buf.position(buf.position() + (sizePer * len).toInt())
        }
    }
}
