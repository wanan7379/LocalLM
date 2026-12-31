package io.locallm.app.media

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** PCM 与 WAV 互转 */
object Pcm {

    fun toWav(pcm: ByteArray, rate: Int, channels: Int, out: File): File {
        val header = ByteArray(44)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val dataLen = pcm.size
        bb.put("RIFF".toByteArray())
        bb.putInt(36 + dataLen)
        bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray())
        bb.putInt(16)
        bb.putShort(1)
        bb.putShort(channels.toShort())
        bb.putInt(rate)
        bb.putInt(rate * channels * 2)
        bb.putShort((channels * 2).toShort())
        bb.putShort(16)
        bb.put("data".toByteArray())
        bb.putInt(dataLen)
        out.outputStream().use { os ->
            os.write(header)
            os.write(pcm)
        }
        return out
    }

    /** 交错双声道 → 单声道，并线性重采样到目标采样率 */
    fun toMono16k(pcm: ByteArray, srcRate: Int, srcChannels: Int, dstRate: Int = 16000): ByteArray {
        val shorts = ShortArray(pcm.size / 2)
        ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        val mono = if (srcChannels <= 1) shorts else ShortArray(shorts.size / srcChannels) { i ->
            var sum = 0
            for (c in 0 until srcChannels) sum += shorts[i * srcChannels + c].toInt()
            (sum / srcChannels).toShort()
        }
        val resampled = if (srcRate == dstRate) mono else {
            val ratio = dstRate.toDouble() / srcRate
            val n = (mono.size * ratio).toInt().coerceAtLeast(1)
            ShortArray(n) { i ->
                val pos = i / ratio
                val i0 = pos.toInt().coerceIn(0, mono.size - 1)
                val i1 = (i0 + 1).coerceIn(0, mono.size - 1)
                val frac = pos - i0
                (mono[i0] * (1 - frac) + mono[i1] * frac).toInt().toShort()
            }
        }
        val out = ByteBuffer.allocate(resampled.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in resampled) out.putShort(s)
        return out.array()
    }

    fun concat(chunks: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        chunks.forEach { out.write(it) }
        return out.toByteArray()
    }
}
