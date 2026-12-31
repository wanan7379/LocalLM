package io.locallm.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.locallm.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * 用 Releases 做自动更新（GitHub 为主，Gitee 国内镜像备用）：
 * 1. 查最新 release 的 tag，和当前 versionName 比较
 * 2. 下载 release 里的 .apk 资产（带进度）
 * 3. 走 FileProvider 拉起系统安装器
 */
object UpdateManager {

    private const val REPO = "wanan7379/LocalLM"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val PAGE = "https://github.com/$REPO/releases/latest"
    /** 国内镜像：GitHub 不通时改走 Gitee（tag / 资产名保持一致） */
    private const val GITEE_REPO = "wananonline/LocalLM"
    private const val GITEE_API = "https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest"
    private const val GITEE_PAGE = "https://gitee.com/$GITEE_REPO/releases/latest"

    enum class Phase { IDLE, CHECKING, LATEST, AVAILABLE, DOWNLOADING, READY, ERROR }

    data class Release(
        val tag: String,
        val version: String,
        val notes: String,
        val page: String,
        val apk: String?,
        val mirror: Boolean = false,
    )

    data class State(
        val phase: Phase = Phase.IDLE,
        val release: Release? = null,
        val progress: Int = 0,
        val message: String? = null,
        val file: String? = null,
    )

    val versionName: String get() = BuildConfig.VERSION_NAME

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    @Synchronized
    fun check() {
        val phase = _state.value.phase
        if (phase == Phase.CHECKING || phase == Phase.DOWNLOADING) return
        _state.value = State(Phase.CHECKING)
        Thread({
            try {
                // GitHub 优先，失败（超时 / 403 / 限流）自动切到 Gitee 镜像
                val release = runCatching { fetch(API, mirror = false) }
                    .getOrElse { fetch(GITEE_API, mirror = true) }
                _state.value = if (newer(release.version, BuildConfig.VERSION_NAME)) {
                    State(Phase.AVAILABLE, release)
                } else {
                    State(Phase.LATEST, release)
                }
            } catch (e: Exception) {
                _state.value = State(Phase.ERROR, message = "检查失败：${e.message ?: e.javaClass.simpleName}")
            }
        }, "update-check").apply { isDaemon = true }.start()
    }

    /** 拉一个 release；Gitee 的资产列表可能为空，用固定文件名拼下载地址 */
    private fun fetch(api: String, mirror: Boolean): Release {
        val req = Request.Builder()
            .url(api)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LocalLM/${BuildConfig.VERSION_NAME}")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val obj = JSONObject(resp.body!!.string())
            val tag = obj.optString("tag_name").ifBlank { "v0.0.0" }
            val version = tag.removePrefix("v").removePrefix("V").trim()
            var apk: String? = null
            val assets: JSONArray = obj.optJSONArray("assets") ?: JSONArray()
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apk = a.optString("browser_download_url")
                    break
                }
            }
            if (apk.isNullOrBlank() && mirror && tag.isNotBlank()) {
                apk = "https://gitee.com/$GITEE_REPO/releases/download/$tag/LocalLM-$version-arm64-debug.apk"
            }
            return Release(
                tag = tag,
                version = version,
                notes = obj.optString("body", "").take(800),
                page = obj.optString("html_url", if (mirror) GITEE_PAGE else PAGE),
                apk = apk,
                mirror = mirror,
            )
        }
    }

    /** 已下载就直接装，否则先下载 */
    fun install(ctx: Context) {
        val current = _state.value
        val ready = current.file?.let { File(it) }
        if (current.phase == Phase.READY && ready != null && ready.exists()) {
            launchInstaller(ctx, ready)
            return
        }
        val release = current.release ?: return
        val url = release.apk
        if (url.isNullOrBlank()) {
            _state.value = current.copy(phase = Phase.ERROR, message = "该版本没有 APK 资产，请到发布页手动下载")
            openPage(ctx, release.page)
            return
        }
        if (current.phase == Phase.DOWNLOADING) return
        _state.value = State(Phase.DOWNLOADING, release, 0)
        Thread({
            val dest = File(ctx.cacheDir, "LocalLM-${release.version}.apk")
            try {
                if (dest.exists()) dest.delete()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "LocalLM/${BuildConfig.VERSION_NAME}")
                    .header("Accept", "application/octet-stream")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body ?: error("空响应")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        FileOutputStream(dest).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var got = 0L
                            var last = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                if (total > 0) {
                                    val p = (got * 100 / total).toInt()
                                    if (p != last) {
                                        last = p
                                        _state.value = _state.value.copy(progress = p)
                                    }
                                }
                            }
                        }
                    }
                }
                _state.value = _state.value.copy(phase = Phase.READY, progress = 100, file = dest.absolutePath)
                launchInstaller(ctx, dest)
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    phase = Phase.ERROR,
                    message = "下载失败：${e.message ?: e.javaClass.simpleName}",
                )
            }
        }, "update-download").apply { isDaemon = true }.start()
    }

    fun openPage(ctx: Context, url: String = PAGE) {
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun launchInstaller(ctx: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
        ) {
            _state.value = _state.value.copy(
                phase = Phase.READY,
                message = "已下载，需要在系统里允许「安装未知应用」，再点一次安装",
            )
            runCatching {
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${ctx.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }.onFailure {
            _state.value = _state.value.copy(
                phase = Phase.ERROR,
                message = "拉起安装器失败：${it.message}",
            )
        }
    }

    /** 版本号逐段比较：0.10.0 > 0.9.0 */
    private fun newer(remote: String, local: String): Boolean {
        val a = remote.split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        val b = local.split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
