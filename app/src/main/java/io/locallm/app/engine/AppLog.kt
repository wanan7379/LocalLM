package io.locallm.app.engine

import io.locallm.app.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用级运行日志：服务生命周期、启动失败、异常都在这里留一份，
 * 同时落到 files/logs/app.log，界面上能直接看和复制，不用连 adb 抓 logcat。
 */
object AppLog {

    private const val MAX_LINES = 800
    private const val MAX_BYTES = 512L * 1024

    data class Entry(val time: String, val level: String, val tag: String, val text: String) {
        override fun toString(): String = "$time $level/$tag: $text"
    }

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
    private val lines = ArrayDeque<String>()
    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()

    private fun file(): File = File(App.ctx.filesDir, "logs/app.log").apply {
        parentFile?.mkdirs()
        if (exists() && length() > MAX_BYTES) {
            runCatching { copyTo(File(parentFile, "app.log.1"), overwrite = true) }
            delete()
        }
    }

    @Synchronized
    private fun append(level: String, tag: String, message: String) {
        val line = Entry(fmt.format(Date()), level, tag, message).toString()
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        _text.value = lines.joinToString("\n")
        runCatching { file().appendText(line + "\n") }
        if (level == "E") android.util.Log.e("LocalLM/$tag", message)
        else android.util.Log.i("LocalLM/$tag", message)
    }

    fun info(tag: String, message: String) = append("I", tag, message)

    fun error(tag: String, message: String) = append("E", tag, message)

    /** 记录一次异常（含调用栈首行） */
    fun throwable(tag: String, e: Throwable) {
        append("E", tag, "${e.javaClass.simpleName}: ${e.message}")
    }

    fun read(): String = _text.value

    fun clear() {
        synchronized(this) {
            lines.clear()
            _text.value = ""
            runCatching { file().delete() }
        }
    }

    fun logFile(): File = File(App.ctx.filesDir, "logs/app.log")
}
