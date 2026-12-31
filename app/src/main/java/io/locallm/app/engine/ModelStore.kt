package io.locallm.app.engine

import android.net.Uri
import io.locallm.app.App
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class ModelInfo(val file: File) {
    val name: String get() = file.name
    val sizeMb: Long get() = file.length() / (1024 * 1024)
    val sizeLabel: String get() = ModelMeta.sizeLabel(file.length())
    /** 文件名里的量化，如 Q4_K_M；没有就空 */
    val quant: String get() = ModelMeta.quant(file.name)
    /** 文件名里的参数量，如 0.5B */
    val params: String get() = ModelMeta.params(file.name)
    /** 配了 mmproj 才算能看图 */
    val vision: Boolean get() = ModelStore.mmprojFor(file) != null
    /** 只有 F32 权重能直接微调 */
    val trainable: Boolean get() = ModelMeta.trainable(file.name)
}

object ModelStore {

    private const val PREF = "locallm"
    private const val KEY_ACTIVE = "active_model"

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun dir(): File = File(App.ctx.filesDir, "models").apply { mkdirs() }

    fun cacheDir(): File = File(App.ctx.cacheDir, "work").apply { mkdirs() }

    fun list(): List<ModelInfo> =
        dir().listFiles { f -> f.isFile && isChatModel(f) }
            ?.sortedByDescending { it.lastModified() }
            ?.map { ModelInfo(it) }
            ?: emptyList()

    /** 视觉投影文件（mmproj-*.gguf）只是附属文件，不能当对话模型 */
    fun isChatModel(file: File): Boolean =
        file.name.endsWith(".gguf", ignoreCase = true) && !file.name.startsWith("mmproj-")

    /** whisper 转写模型（.bin） */
    fun listWhisper(): List<ModelInfo> =
        dir().listFiles { f -> f.isFile && f.name.endsWith(".bin") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { ModelInfo(it) }
            ?: emptyList()

    fun activePath(): String? = App.ctx.getSharedPreferences(PREF, 0).getString(KEY_ACTIVE, null)

    /** 当前对话模型：只认 gguf，whisper 的 .bin 与 mmproj 混进来会让列表/对话错乱 */
    fun active(): File? {
        val p = activePath() ?: return null
        val f = File(p)
        return if (f.exists() && isChatModel(f)) f else null
    }

    fun setActive(file: File) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putString(KEY_ACTIVE, file.absolutePath).apply()
    }

    /** 视觉模型对应的 mmproj 文件 */
    fun setMmproj(model: File, mmproj: File) {
        App.ctx.getSharedPreferences(PREF, 0).edit()
            .putString("mmproj:${model.name}", mmproj.absolutePath).apply()
    }

    fun mmprojFor(model: File): File? {
        val p = App.ctx.getSharedPreferences(PREF, 0).getString("mmproj:${model.name}", null) ?: return null
        return File(p).takeIf { it.exists() }
    }

    fun delete(file: File) {
        if (activePath() == file.absolutePath) {
            App.ctx.getSharedPreferences(PREF, 0).edit().remove(KEY_ACTIVE).apply()
        }
        file.delete()
    }

    /** 从系统文件选择器导入 gguf */
    fun import(uri: Uri, onProgress: (Long, Long) -> Unit): File {
        val name = queryName(uri) ?: "imported-${System.currentTimeMillis()}.gguf"
        val target = uniqueFile(name)
        App.ctx.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "无法读取所选文件" }
            target.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                    onProgress(total, -1L)
                }
            }
        }
        return target
    }

    /** 通过 URL 下载模型（支持断点无关的简单直连下载） */
    fun download(url: String, onProgress: (Long, Long) -> Unit): File {
        val req = Request.Builder().url(url).header("User-Agent", "LocalLM/0.1").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("下载失败 HTTP ${resp.code}")
            val total = resp.body?.contentLength() ?: -1L
            val name = url.substringBefore('?').substringAfterLast('/')
                .ifBlank { "model-${System.currentTimeMillis()}.gguf" }
                .let { if (it.endsWith(".gguf") || it.endsWith(".bin")) it else "$it.gguf" }
            val target = uniqueFile(name)
            val part = File(target.parentFile, target.name + ".part")
            resp.body!!.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var got = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        onProgress(got, total)
                    }
                }
            }
            part.renameTo(target)
            return target
        }
    }

    private fun uniqueFile(name: String): File {
        val ext = name.substringAfterLast('.', "gguf")
        val base = name.removeSuffix(".$ext")
        var f = File(dir(), name)
        var i = 1
        while (f.exists()) {
            f = File(dir(), "$base-$i.$ext")
            i++
        }
        return f
    }

    private fun queryName(uri: Uri): String? {
        val cursor = App.ctx.contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && it.moveToFirst()) return it.getString(idx)
        }
        return null
    }
}
