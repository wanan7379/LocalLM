package io.locallm.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * 公网访问的两个可选通道，都只在「聚合接口」前面加一层转发，不改网关接口本身：
 *
 * - cloudflared 快速隧道：临时 `https://xxx.trycloudflare.com` 域名，免登录、无需公网 IP
 * - EasyTier 组网：把设备拉进虚拟内网，用 10.x 虚拟 IP 直连网关端口
 *
 * 二进制放到 `bin/` 或加入 PATH 即可；没装时开关保持关闭并提示路径。
 */
object Tunnel {

    private val cfUrlRe = Regex("""https://[A-Za-z0-9.-]+\.trycloudflare\.com""")
    private val ipv4Re = Regex("""\b(?:10|172|192)\.\d{1,3}\.\d{1,3}\.\d{1,3}\b""")

    // ---------------- cloudflared ----------------

    var cloudflaredOn by mutableStateOf(false)
    var cloudflaredState by mutableStateOf("未开启")
    var cloudflaredUrl by mutableStateOf("")
    var cloudflaredLog by mutableStateOf("")
    private var cfProc: Process? = null

    // ---------------- EasyTier ----------------

    var easyOn by mutableStateOf(false)
    var easyState by mutableStateOf("未开启")
    var easyIp by mutableStateOf("")
    var easyLog by mutableStateOf("")
    var easyNetwork by mutableStateOf("locallm")
    var easySecret by mutableStateOf("")
    var easyPeer by mutableStateOf("")
    private var easyProc: Process? = null

    fun cloudflaredBin(): File? = locate("cloudflared")

    /** 官方二进制名是 easytier-core，也接受简写 easytier */
    fun easytierBin(): File? = locate("easytier-core") ?: locate("easytier")

    private fun locate(name: String): File? {
        val local = Engine.bin(name)
        if (local.exists()) return local
        val pathVar = System.getenv("PATH").orEmpty()
        if (pathVar.isBlank()) return null
        return pathVar.split(File.pathSeparator)
            .map { File(it.trim(), name) }
            .firstOrNull { it.exists() && it.canExecute() }
    }

    val cloudflaredHint: String get() = "把 cloudflared 放到 ${Engine.bin("cloudflared").absolutePath} 或加入 PATH"

    val easytierHint: String get() = "把 easytier-core 放到 ${Engine.bin("easytier-core").absolutePath} 或加入 PATH"

    @Synchronized
    fun startCloudflared(port: Int) {
        if (cfProc != null) return
        val exe = cloudflaredBin()
        if (exe == null) {
            cloudflaredOn = false
            cloudflaredState = "未安装 · $cloudflaredHint"
            return
        }
        cloudflaredState = "启动中"
        cloudflaredUrl = ""
        cloudflaredLog = ""
        val args = listOf(
            exe.absolutePath,
            "tunnel",
            "--no-autoupdate",
            "--url", "http://127.0.0.1:$port",
        )
        Engine.appLog("I", "cloudflared 启动：聚合接口 $port")
        val p = try {
            ProcessBuilder(args).directory(Engine.root).redirectErrorStream(true).start()
        } catch (e: Exception) {
            cloudflaredState = "启动失败：${e.message}"
            Engine.appLog("E", "cloudflared 启动失败：${e.message}")
            return
        }
        cfProc = p
        cloudflaredOn = true
        Thread {
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    cloudflaredLog = (cloudflaredLog + line + "\n").takeLast(4000)
                    val m = cfUrlRe.find(line)
                    if (m != null && cloudflaredUrl.isBlank()) {
                        cloudflaredUrl = m.value
                        cloudflaredState = "已连接"
                        Engine.appLog("I", "cloudflared 隧道就绪：${m.value}")
                    }
                }
            }
            cfProc = null
            cloudflaredOn = false
            cloudflaredUrl = ""
            cloudflaredState = "已断开（看下面的日志）"
        }.apply { isDaemon = true }.start()
        Thread {
            Thread.sleep(12_000)
            if (cloudflaredOn && cloudflaredUrl.isBlank()) {
                cloudflaredState = "启动中 · 还没拿到域名，看日志确认网络"
            }
        }.apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stopCloudflared() {
        val p = cfProc
        cfProc = null
        runCatching { p?.destroy() }
        cloudflaredOn = false
        cloudflaredUrl = ""
        cloudflaredState = "已关闭"
    }

    @Synchronized
    fun startEasyTier() {
        if (easyProc != null) return
        val exe = easytierBin()
        if (exe == null) {
            easyOn = false
            easyState = "未安装 · $easytierHint"
            return
        }
        if (easyNetwork.isBlank()) {
            easyOn = false
            easyState = "请先填网络名"
            return
        }
        easyState = "启动中"
        easyIp = ""
        easyLog = ""
        val args = buildList {
            add(exe.absolutePath)
            add("--network-name"); add(easyNetwork.trim())
            if (easySecret.isNotBlank()) {
                add("--network-secret"); add(easySecret.trim())
            }
            if (easyPeer.isNotBlank()) {
                add("--peers"); add(easyPeer.trim())
            }
            add("--dhcp")
        }
        Engine.appLog("I", "EasyTier 启动：网络 ${easyNetwork.trim()}")
        val p = try {
            ProcessBuilder(args).directory(Engine.root).redirectErrorStream(true).start()
        } catch (e: Exception) {
            easyState = "启动失败：${e.message}"
            Engine.appLog("E", "EasyTier 启动失败：${e.message}")
            return
        }
        easyProc = p
        easyOn = true
        Thread {
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    easyLog = (easyLog + line + "\n").takeLast(4000)
                    val m = ipv4Re.find(line)
                    if (m != null && easyIp.isBlank()) {
                        easyIp = m.value
                        easyState = "已组网"
                        Engine.appLog("I", "EasyTier 虚拟 IP：${m.value}")
                    }
                }
            }
            easyProc = null
            easyOn = false
            easyIp = ""
            easyState = "已断开（看下面的日志）"
        }.apply { isDaemon = true }.start()
        Thread {
            Thread.sleep(12_000)
            if (easyOn && easyIp.isBlank()) easyState = "启动中 · 还没拿到虚拟 IP，看日志确认网络"
        }.apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stopEasyTier() {
        val p = easyProc
        easyProc = null
        runCatching { p?.destroy() }
        easyOn = false
        easyIp = ""
        easyState = "已关闭"
    }

    fun shutdown() {
        stopCloudflared()
        stopEasyTier()
    }

    /** 当前可给别人的地址（隧道域名 / 虚拟 IP / 局域网 IP / 本机） */
    fun publicUrls(port: Int): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (cloudflaredUrl.isNotBlank()) out.add("cloudflared" to "$cloudflaredUrl/v1")
        if (easyIp.isNotBlank()) out.add("EasyTier" to "http://$easyIp:$port/v1")
        Engine.lanIp()?.let { out.add("局域网" to "http://$it:$port/v1") }
        out.add("本机" to "http://127.0.0.1:$port/v1")
        return out
    }
}
