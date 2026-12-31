package io.locallm.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/** 任意音频容器（wav/mp3/m4a/aac/flac）→ 16 kHz 单声道 WAV */
object AudioDecoder {

    fun toWav(ctx: Context, uri: Uri, out: File): File? {
        val fd = try {
            ctx.contentResolver.openFileDescriptor(uri, "r")
        } catch (_: Exception) {
            null
        } ?: return null

        fd.use { pfd ->
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(pfd.fileDescriptor)
                var track = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        track = i
                        format = f
                        break
                    }
                }
                if (track < 0 || format == null) return null
                extractor.selectTrack(track)

                val mime = format.getString(MediaFormat.KEY_MIME)!!
                if (mime == "audio/raw") {
                    // 已是 PCM
                    val bytes = readAll(extractor)
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val ch = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    return Pcm.toWav(Pcm.toMono16k(bytes, rate, ch), 16000, 1, out)
                }

                val codec = MediaCodec.createDecoderByType(mime)
                codec.configure(format, null, null, 0)
                codec.start()

                val pcm = ByteArrayOutputStream()
                val info = MediaCodec.BufferInfo()
                var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var srcCh = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var sawInputEos = false
                var sawOutputEos = false

                while (!sawOutputEos) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx >= 0 -> {
                            if (info.size > 0) {
                                val buf = codec.getOutputBuffer(outIdx)!!
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                val chunk = ByteArray(info.size)
                                buf.get(chunk)
                                pcm.write(chunk)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawOutputEos = true
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            srcCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }

                codec.stop()
                codec.release()
                extractor.release()
                val bytes = pcm.toByteArray()
                if (bytes.isEmpty()) return null
                return Pcm.toWav(Pcm.toMono16k(bytes, srcRate, srcCh), 16000, 1, out)
            } catch (_: Exception) {
                return null
            }
        }
    }

    private fun readAll(extractor: MediaExtractor): ByteArray {
        val out = ByteArrayOutputStream()
        val tmp = ByteArray(64 * 1024)
        while (true) {
            val n = extractor.readSampleData(java.nio.ByteBuffer.wrap(tmp), 0)
            if (n < 0) break
            out.write(tmp, 0, n)
            extractor.advance()
        }
        return out.toByteArray()
    }
}
