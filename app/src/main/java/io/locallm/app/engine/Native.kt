package io.locallm.app.engine

import android.content.Context
import io.locallm.app.App
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

/**
 * 原生可执行文件都放在 jniLibs 里（必须以 lib*.so 命名才会被打包），
 * APK 安装时被解压到 nativeLibraryDir，该目录允许 exec。
 */
object NativeBin {
    private fun dir(ctx: Context): File = File(ctx.applicationInfo.nativeLibraryDir)

    fun server(ctx: Context = App.ctx): File = File(dir(ctx), "libllamaserver.so")

    /** Vulkan 后端版本：单独打包，Android 9+ 才用，老系统继续走 CPU 版 */
    fun serverVulkan(ctx: Context = App.ctx): File = File(dir(ctx), "libllamaserver_vk.so")

    fun serverFor(gpu: Boolean, ctx: Context = App.ctx): File {
        val vk = serverVulkan(ctx)
        return if (gpu && vk.exists()) vk else server(ctx)
    }

    fun finetune(ctx: Context = App.ctx): File = File(dir(ctx), "libllamafinetune.so")

    fun quantize(ctx: Context = App.ctx): File = File(dir(ctx), "libllamaquantize.so")

    fun available(): Boolean = server().exists() && finetune().exists()
}

/**
 * 启动一个原生子进程，并按行（\n 或 \r）回调输出。
 * 训练进度条使用 \r 刷新，所以这里把 \r 也当作行分隔符。
 */
class ProcRunner(private val tag: String) {

    @Volatile
    private var proc: Process? = null

    @Volatile
    var running: Boolean = false
        private set

    fun start(
        bin: File,
        args: List<String>,
        logFile: File,
        onLine: (String) -> Unit,
        onExit: (Int) -> Unit,
    ) {
        check(!running) { "$tag is already running" }
        bin.setExecutable(true, false)

        val ctx = App.ctx
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
        pb.directory(ctx.filesDir)
        pb.redirectErrorStream(true)
        pb.environment().apply {
            put("LD_LIBRARY_PATH", ctx.applicationInfo.nativeLibraryDir)
            put("HOME", ctx.filesDir.absolutePath)
            put("TMPDIR", ctx.cacheDir.absolutePath)
        }

        logFile.parentFile?.mkdirs()
        val log = BufferedWriter(OutputStreamWriter(FileOutputStream(logFile), Charsets.UTF_8))

        val p = pb.start()
        proc = p
        running = true

        Thread({
            try {
                val reader = InputStreamReader(p.inputStream, Charsets.UTF_8)
                val sb = StringBuilder()
                val buf = CharArray(4096)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    for (i in 0 until n) {
                        val c = buf[i]
                        if (c == '\n' || c == '\r') {
                            if (sb.isNotEmpty()) {
                                val line = sb.toString()
                                sb.setLength(0)
                                log.write(line)
                                log.write("\n")
                                onLine(line)
                            }
                        } else {
                            sb.append(c)
                        }
                    }
                }
                if (sb.isNotEmpty()) {
                    val line = sb.toString()
                    log.write(line)
                    log.write("\n")
                    onLine(line)
                }
            } catch (_: Exception) {
                // 进程被终止时读取会抛异常，忽略
            } finally {
                try {
                    log.flush()
                    log.close()
                } catch (_: Exception) {
                }
            }

            val code = try {
                p.waitFor()
            } catch (_: Exception) {
                -1
            }
            running = false
            proc = null
            onExit(code)
        }, "$tag-reader").apply { isDaemon = true }.start()
    }

    fun stop() {
        val p = proc ?: return
        p.destroy()
        try {
            if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
        } catch (_: Exception) {
            p.destroyForcibly()
        }
        proc = null
        running = false
    }
}
