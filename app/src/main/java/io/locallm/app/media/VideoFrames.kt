package io.locallm.app.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.ByteArrayOutputStream
import android.util.Base64

/** 视频 → 若干关键帧（不依赖 ffmpeg，纯 Android API） */
object VideoFrames {

    fun extract(ctx: Context, uri: Uri, count: Int = 4, maxPx: Int = 512): List<Bitmap> {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val out = ArrayList<Bitmap>()
            if (durMs <= 0) {
                mmr.getFrameAtTime(0)?.let { out.add(scale(it, maxPx)) }
            } else {
                for (i in 0 until count) {
                    val t = durMs * 1000L * (i + 1) / (count + 1)
                    val f = mmr.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: mmr.getFrameAtTime(t)
                    if (f != null) out.add(scale(f, maxPx))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        } finally {
            mmr.release()
        }
    }

    private fun scale(src: Bitmap, maxPx: Int): Bitmap {
        val s = minOf(1f, maxPx.toFloat() / maxOf(src.width, src.height))
        return if (s < 1f) Bitmap.createScaledBitmap(
            src,
            (src.width * s).toInt().coerceAtLeast(1),
            (src.height * s).toInt().coerceAtLeast(1),
            true,
        ) else src
    }

    fun toBase64(bmp: Bitmap, quality: Int = 85): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
