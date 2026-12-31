package io.locallm.app.media

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.FileOutputStream

/** 16 kHz 单声道 PCM 录音，直接产出可喂给 llama-server 的 WAV */
object AudioCapture {

    private const val RATE = 16000

    private var rec: AudioRecord? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    var startedAt: Long = 0L
        private set

    val isRecording: Boolean get() = running

    fun start(ctx: Context): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = maxOf(min, RATE * 2)
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, bufSize * 2,
            )
        } catch (_: Exception) {
            return false
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            return false
        }
        startedAt = System.currentTimeMillis()
        val pcm = File(ctx.cacheDir, "rec_$startedAt.pcm")
        rec = r
        running = true
        r.startRecording()
        worker = Thread {
            FileOutputStream(pcm).use { out ->
                val buf = ByteArray(bufSize)
                while (running) {
                    val n = r.read(buf, 0, buf.size)
                    if (n > 0) out.write(buf, 0, n)
                }
            }
        }.also { it.start() }
        return true
    }

    /** 结束录音，返回 16k 单声道 WAV 文件 */
    fun stop(ctx: Context): File? {
        if (!running) return null
        running = false
        try {
            rec?.stop()
        } catch (_: Exception) {
        }
        rec?.release()
        rec = null
        worker?.join(1500)
        worker = null
        val pcm = File(ctx.cacheDir, "rec_${startedAt}.pcm")
        if (!pcm.exists()) return null
        val wav = File(ctx.cacheDir, "rec_${startedAt}.wav")
        return try {
            Pcm.toWav(pcm.readBytes(), RATE, 1, wav)
            pcm.delete()
            wav
        } catch (_: Exception) {
            null
        }
    }
}
