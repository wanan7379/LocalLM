package io.locallm.app.engine

import io.locallm.app.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** 隧道状态：on=进程在跑，url=cloudflared 域名或 EasyTier 虚拟 IP */
data class TunnelStatus(
    val on: Boolean = false,
    val state: String = "未开启",
    val url: String = "",
    val log: String = "",
)

/**
 * 公网访问的两个可选通道，都只在「聚合接口」前面加一层转发，不改网关接口本身：
 *
 * - cloudflared 快速隧道：临时 `https://xxx.trycloudflare.com` 域名
 * - EasyTier 组网：拉进虚拟内网，用 10.x 虚拟 IP 直连网关端口
 *
 * Android 上要执行外部二进制，必须把它按 `libcloudflared.so` / `libeasytier.so`
 * 放进 jniLibs（解压到 nativeLibraryDir 才允许 exec），或手动放到 files/bin/ 下。
 */
object Tunnel {

    private const val PREF = "tunnel"
    private val cfUrl = Regex("""https://[A-Za-z0-9.-]+\.trycloudflare\.com""")
    private val ipv4 = Regex("""\b(?:10|172|192)\.\d{1,3}\.\d{1,3}\.\d{1,3}\b""")

    private val _cloudflared = MutableStateFlow(TunnelStatus())
    val cloudflared: StateFlow<TunnelStatus> = _cloudflared.asStateFlow()

    private val _easy = MutableStateFlow(TunnelStatus())
    val easy: StateFlow<TunnelStatus> = _easy.asStateFlow()

    private var cfRunner: ProcRunner? = null
    private var etRunner: ProcRunner? = null

    private fun prefs() = App.ctx.getSharedPreferences(PREF, 0)

    var easyNetwork: String
        get() = prefs().getString("network", "locallm") ?: "locallm"
        set(v) {
            prefs().edit().putString("network", v).apply()
        }

    var easySecret: String
        get() = prefs().getString("secret", "") ?: ""
        set(v) {
            prefs().edit().putString("secret", v).apply()
        }

    var easyPeer: String
        get() = prefs().getString("peer", "") ?: ""
        set(v) {
            prefs().edit().putString("peer", v).apply()
        }

    fun cloudflaredBin(): File? = locate("cloudflared")

    fun easytierBin(): File? = locate("easytier-core")

    val cloudflaredHint: String get() = "未安装：把 libcloudflared.so 放进 jniLibs 或 ${File(App.ctx.filesDir, "bin/cloudflared").absolutePath}"

    val easytierHint: String get() = "未安装：把 libeasytier.so 放进 jniLibs 或 ${File(App.ctx.filesDir, "bin/easytier-core").absolutePath}"

    private fun locate(name: String): File? {
        val ctx = App.ctx
        val candidates = listOf(
            File(ctx.applicationInfo.nativeLibraryDir, "lib$name.so"),
            File(ctx.filesDir, "bin/$name"),
            File(ctx.filesDir, name),
        )
        return candidates.firstOrNull { it.exists() }
    }

    @Synchronized
    fun startCloudflared(port: Int) {
        if (cfRunner != null) return
        val bin = cloudflaredBin()
        if (bin == null) {
            _cloudflared.value = TunnelStatus(state = cloudflaredHint)
            return
        }
        val runner = ProcRunner("cloudflared")
        cfRunner = runner
        _cloudflared.value = TunnelStatus(on = true, state = "启动中")
        AppLog.info("tunnel", "cloudflared 启动：聚合接口 $port")
        runner.start(
            bin,
            listOf("tunnel", "--no-autoupdate", "--url", "http://127.0.0.1:$port"),
            File(App.ctx.filesDir, "logs/cloudflared.log"),
            onLine = { line ->
                val cur = _cloudflared.value
                val m = cfUrl.find(line)
                _cloudflared.value = cur.copy(
                    url = if (cur.url.isBlank() && m != null) m.value else cur.url,
                    state = if (m != null) "已连接" else cur.state,
                    log = (cur.log + line + "\n").takeLast(4000),
                )
            },
            onExit = { code ->
                cfRunner = null
                _cloudflared.value = _cloudflared.value.copy(
                    on = false,
                    url = "",
                    state = if (code == 0) "已关闭" else "已断开（退出码 $code）",
                )
            },
        )
    }

    @Synchronized
    fun stopCloudflared() {
        cfRunner?.stop()
        cfRunner = null
        _cloudflared.value = TunnelStatus(state = "已关闭")
    }

    @Synchronized
    fun startEasyTier() {
        if (etRunner != null) return
        val bin = easytierBin()
        if (bin == null) {
            _easy.value = TunnelStatus(state = easytierHint)
            return
        }
        val net = easyNetwork.trim()
        if (net.isEmpty()) {
            _easy.value = TunnelStatus(state = "请先填网络名")
            return
        }
        val args = buildList {
            add("--network-name")
            add(net)
            if (easySecret.isNotBlank()) {
                add("--network-secret"); add(easySecret.trim())
            }
            if (easyPeer.isNotBlank()) {
                add("--peers"); add(easyPeer.trim())
            }
            add("--dhcp")
        }
        val runner = ProcRunner("easytier")
        etRunner = runner
        _easy.value = TunnelStatus(on = true, state = "启动中")
        AppLog.info("tunnel", "EasyTier 启动：网络 $net")
        runner.start(
            bin,
            args,
            File(App.ctx.filesDir, "logs/easytier.log"),
            onLine = { line ->
                val cur = _easy.value
                val m = ipv4.find(line)
                _easy.value = cur.copy(
                    url = if (cur.url.isBlank() && m != null) m.value else cur.url,
                    state = if (m != null) "已组网" else cur.state,
                    log = (cur.log + line + "\n").takeLast(4000),
                )
            },
            onExit = { code ->
                etRunner = null
                _easy.value = _easy.value.copy(
                    on = false,
                    url = "",
                    state = if (code == 0) "已关闭" else "已断开（退出码 $code）",
                )
            },
        )
    }

    @Synchronized
    fun stopEasyTier() {
        etRunner?.stop()
        etRunner = null
        _easy.value = TunnelStatus(state = "已关闭")
    }

    fun shutdown() {
        stopCloudflared()
        stopEasyTier()
    }
}
