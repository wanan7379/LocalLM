package io.locallm.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.engine.Gateway
import io.locallm.app.engine.LogEntry
import io.locallm.app.engine.ServerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ServeScreen(vm: AppViewModel) {
    val instances by vm.instances.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    var lan by remember { mutableStateOf(ServerManager.lanEnabled()) }
    var key by remember { mutableStateOf(ServerManager.apiKey()) }
    var portText by remember { mutableStateOf((Gateway.port() + 1).toString()) }
    var gpu by remember { mutableStateOf(false) }
    var pickedModel by remember { mutableStateOf(models.firstOrNull()) }
    var showModels by remember { mutableStateOf(false) }
    var gpuOk by remember { mutableStateOf(false) }
    var gatewayOn by remember { mutableStateOf(Gateway.enabled()) }
    var gatewayPortText by remember { mutableStateOf(Gateway.port().toString()) }
    var logId by remember { mutableStateOf<String?>(null) }
    val gatewayStatus by vm.gateway.collectAsStateWithLifecycle()
    // 探测要起子进程，放到 IO 线程，别卡住界面
    LaunchedEffect(Unit) {
        gpuOk = withContext(Dispatchers.IO) { vm.gpuAvailable() }
        if (gpuOk) gpu = true
    }
    val running = instances.count { it.running }

    val copy: (String) -> Unit = { v ->
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("locallm", v))
        vm.toast("已复制")
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "本地服务",
            "统一入口 :${gatewayStatus.port} 聚合所有实例的模型；共 ${instances.size} 个实例",
            trailing = {
                when {
                    running > 0 -> Pill("运行中 · $running")
                    instances.any { it.phase == ServerManager.Phase.STARTING } ->
                        Pill("启动中", MaterialTheme.colorScheme.tertiary)
                    instances.any { it.phase == ServerManager.Phase.ERROR } ->
                        Pill("异常", MaterialTheme.colorScheme.error)
                    else -> Pill("已停止", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SectionCard(title = "新增服务") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { showModels = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            pickedModel?.let { ServerManager.shortName(it.file) } ?: "选择模型",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    DropdownMenu(expanded = showModels, onDismissRequest = { showModels = false }) {
                        if (models.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("还没有模型，先去「模型」页下载") },
                                onClick = { showModels = false },
                            )
                        }
                        models.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(ServerManager.shortName(m.file)) },
                                onClick = { pickedModel = m; showModels = false },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("端口（默认 8081，被占用或与网关冲突会自动 +1）") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("GPU 加速（-ngl 99）", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (gpuOk) "已检测到 Vulkan 设备，默认开启；启动失败会自动回退 CPU"
                            else "未检测到可用 GPU（或系统低于 Android 9），使用 CPU 版",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (gpuOk) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = gpu, onCheckedChange = { gpu = it }, enabled = gpuOk)
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val m = pickedModel ?: run {
                            vm.toast("请选择模型")
                            return@Button
                        }
                        val p = portText.toIntOrNull() ?: 8080
                        val id = vm.addInstance(m.file, p, gpu)
                        vm.startInstance(id)
                    },
                    enabled = models.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.height(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("添加并启动")
                }
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "服务实例 · ${instances.size}") {
                if (instances.isEmpty()) {
                    Text(
                        "还没有实例。上面选模型、填端口，点「添加并启动」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                instances.forEach { inst ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                inst.alias,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "端口 ${inst.port} · ${if (inst.gpu) "GPU" else "CPU"} · " +
                                    when (inst.phase) {
                                        ServerManager.Phase.RUNNING -> "运行中"
                                        ServerManager.Phase.STARTING -> "启动中"
                                        ServerManager.Phase.ERROR -> inst.message ?: "异常"
                                        else -> "已停止"
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = when (inst.phase) {
                                    ServerManager.Phase.RUNNING -> MaterialTheme.colorScheme.primary
                                    ServerManager.Phase.ERROR -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        if (inst.phase == ServerManager.Phase.RUNNING ||
                            inst.phase == ServerManager.Phase.STARTING
                        ) {
                            OutlinedButton(
                                onClick = { vm.stopInstance(inst.id) },
                                shape = RoundedCornerShape(10.dp),
                            ) { Text("停止") }
                        } else {
                            OutlinedButton(
                                onClick = { vm.startInstance(inst.id) },
                                shape = RoundedCornerShape(10.dp),
                            ) { Text("启动") }
                        }
                        IconButton(onClick = { logId = inst.id }) {
                            Icon(
                                Icons.Filled.List,
                                contentDescription = "查看日志",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { vm.removeInstance(inst.id) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "移除实例",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "统一入口 · 多模型聚合") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "一个端口拿到全部模型",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            when {
                                gatewayStatus.running ->
                                    "已运行 http://${if (lan) ServerManager.lanIp() ?: "127.0.0.1" else "127.0.0.1"}:${gatewayStatus.port}/v1"
                                gatewayStatus.error != null -> "启动失败：${gatewayStatus.error}"
                                gatewayOn -> "有实例运行时会自动开启"
                                else -> "关闭后只能逐个实例端口访问"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                gatewayStatus.error != null -> MaterialTheme.colorScheme.error
                                gatewayStatus.running -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = gatewayOn,
                        onCheckedChange = {
                            gatewayOn = it
                            vm.setGateway(it)
                        },
                    )
                }
                Row(
                    Modifier.padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = gatewayPortText,
                        onValueChange = { gatewayPortText = it.filter { c -> c.isDigit() }.take(5) },
                        modifier = Modifier.weight(1f),
                        label = { Text("网关端口") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        shape = RoundedCornerShape(12.dp),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            val p = gatewayPortText.toIntOrNull()
                            if (p == null || p !in 1024..65535) {
                                vm.toast("端口范围 1024-65535")
                                return@OutlinedButton
                            }
                            vm.setGatewayPort(p)
                            vm.toast("网关端口改为 $p")
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("应用") }
                }
                val online = instances.filter { it.running }
                Text(
                    if (online.isEmpty()) "还没有运行中的实例"
                    else "/v1/models 会返回 ${online.size} 个模型：" + online.joinToString("、") { it.alias },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (gatewayStatus.running) {
                    val host = if (lan) ServerManager.lanIp() ?: "127.0.0.1" else "127.0.0.1"
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { copy("http://$host:${gatewayStatus.port}/v1") },
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("复制 Base URL") }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            val cf by vm.cloudflared.collectAsStateWithLifecycle()
            val et by vm.easyTier.collectAsStateWithLifecycle()
            val cfInstalled = vm.cloudflaredInstalled()
            val etInstalled = vm.easytierInstalled()
            var easyNet by remember { mutableStateOf(io.locallm.app.engine.Tunnel.easyNetwork) }
            var easySecret by remember { mutableStateOf(io.locallm.app.engine.Tunnel.easySecret) }
            var easyPeer by remember { mutableStateOf(io.locallm.app.engine.Tunnel.easyPeer) }
            SectionCard(title = "公网访问 · 可选") {
                Text(
                    "cloudflared 给临时 https 域名（免登录），EasyTier 把设备拉进虚拟内网用虚拟 IP 直连；" +
                        "两者都只是在聚合接口前加一层转发，接口本身不变。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("cloudflared 隧道", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when {
                                !cfInstalled -> io.locallm.app.engine.Tunnel.cloudflaredHint
                                !gatewayStatus.running && !cf.on -> "聚合接口未运行，先在上面打开"
                                else -> cf.state
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                cf.url.isNotBlank() -> MaterialTheme.colorScheme.primary
                                !cfInstalled -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = cf.on,
                        onCheckedChange = { vm.setCloudflared(it) },
                        enabled = cfInstalled && (gatewayStatus.running || cf.on),
                    )
                }
                if (cf.url.isNotBlank()) {
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${cf.url}/v1",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { copy("${cf.url}/v1") },
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("复制") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("EasyTier 组网", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when {
                                !etInstalled -> io.locallm.app.engine.Tunnel.easytierHint
                                et.url.isNotBlank() -> "${et.state} · 虚拟 IP ${et.url}"
                                else -> et.state
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                et.url.isNotBlank() -> MaterialTheme.colorScheme.primary
                                !etInstalled -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = et.on,
                        onCheckedChange = { vm.setEasyTier(it) },
                        enabled = etInstalled,
                    )
                }
                if (etInstalled) {
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = easyNet,
                            onValueChange = { easyNet = it; vm.setEasyNetwork(it) },
                            modifier = Modifier.weight(1f),
                            label = { Text("网络名") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            shape = RoundedCornerShape(12.dp),
                            maxLines = 1,
                        )
                        OutlinedTextField(
                            value = easySecret,
                            onValueChange = { easySecret = it; vm.setEasySecret(it) },
                            modifier = Modifier.weight(1f),
                            label = { Text("网络密码") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            shape = RoundedCornerShape(12.dp),
                            maxLines = 1,
                        )
                    }
                    OutlinedTextField(
                        value = easyPeer,
                        onValueChange = { easyPeer = it; vm.setEasyPeer(it) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        label = { Text("对端 Peer（可空，如 tcp://1.2.3.4:11010）") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        shape = RoundedCornerShape(12.dp),
                        maxLines = 1,
                    )
                    if (et.url.isNotBlank()) {
                        Text(
                            "http://${et.url}:${gatewayStatus.port}/v1",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                val tunLog = (cf.log + et.log).takeLast(1200)
                if (tunLog.isNotBlank()) {
                    Text(
                        tunLog,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState()).padding(top = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            val gatewayLogs by vm.gatewayLogs.collectAsStateWithLifecycle()
            SectionCard(
                title = "链路日志",
                trailing = {
                    OutlinedButton(
                        onClick = { vm.clearGatewayLogs() },
                        enabled = gatewayLogs.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) { Text("清空", style = MaterialTheme.typography.bodySmall) }
                },
            ) {
                if (gatewayLogs.isEmpty()) {
                    Text(
                        "还没有请求。客户端连上聚合入口后，这里会记录来源 IP、模型、状态码与耗时。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "最近 ${gatewayLogs.size} 条 · 来源 / 模型 / 状态 / 耗时",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        gatewayLogs.asReversed().forEach { e -> GatewayLogRow(e) }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "分享给别人用") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("允许局域网访问", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (lan) "网关绑定 0.0.0.0，同网段可访问；实例仍只监听本机" else "仅本机 127.0.0.1 可访问",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = lan,
                        onCheckedChange = {
                            lan = it
                            // 对外开放不能没有钥匙：空白时自动生成一个
                            if (it && key.isBlank()) {
                                key = ServerManager.generateKey()
                                ServerManager.setApiKey(key)
                                vm.toast("已生成 API Key，局域网/公网访问需要带上它")
                            }
                            vm.setLan(it)
                        },
                    )
                }
                if (lan) {
                    Text(
                        "公网调试：路由器上把网关端口转发到本机，或用 cloudflared / frp / ssh -R 建隧道；" +
                            "务必保留 API Key，HTTP 明文不要长期暴露。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = {
                        key = it
                        ServerManager.setApiKey(it)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API Key（留空则无需鉴权）") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
                Row(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            key = ServerManager.generateKey()
                            ServerManager.setApiKey(key)
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("生成密钥") }
                    OutlinedButton(
                        onClick = { copy(key) },
                        enabled = key.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("复制") }
                    OutlinedButton(
                        onClick = {
                            key = ""
                            ServerManager.setApiKey("")
                        },
                        enabled = key.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("清空") }
                }
                if (lan) {
                    val ip = ServerManager.lanIp()
                    val p = if (gatewayStatus.running) gatewayStatus.port
                    else instances.firstOrNull { it.running }?.port ?: Gateway.DEFAULT_PORT
                    Text(
                        ip?.let { "局域网：http://$it:$p/v1" }
                            ?: "未获取到局域网 IP（请连 Wi-Fi 或开热点）",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    "模型列表 /v1/models 永远免鉴权，方便客户端先拉列表；其余接口校验密钥。" +
                        "密钥只发给信任的人；明文 HTTP，别直接暴露公网。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "可用接口") {
                Endpoint("GET", "/v1/models")
                Endpoint("GET", "/v1/logs")
                Endpoint("POST", "/v1/chat/completions")
                Endpoint("POST", "/v1/completions")
                Endpoint("POST", "/v1/embeddings")
                Endpoint("POST", "/v1/audio/transcriptions")
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "调用示例") {
                SelectionContainer {
                    Text(
                        buildString {
                            val port = if (gatewayStatus.running) gatewayStatus.port
                            else instances.firstOrNull { it.running }?.port ?: Gateway.DEFAULT_PORT
                            val host = if (lan) ServerManager.lanIp() ?: "127.0.0.1" else "127.0.0.1"
                            val alias = instances.firstOrNull { it.running }?.alias ?: "local"
                            append("curl http://$host:$port/v1/chat/completions \\\n")
                            append("  -H \"Content-Type: application/json\"")
                            if (key.isNotBlank()) append(" \\\n  -H \"Authorization: Bearer $key\"")
                            append(" \\\n  -d '{\"model\":\"$alias\",")
                            append("\"messages\":[{\"role\":\"user\",")
                            append("\"content\":\"你好\"}]}'\n")
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
                            .padding(12.dp),
                    )
                }
            }

            val logTarget = instances.firstOrNull { it.id == logId }
                ?: instances.firstOrNull { it.running }
                ?: instances.firstOrNull()
            if (logTarget != null) {
                Spacer(Modifier.height(12.dp))
                var logText by remember(logTarget.id) { mutableStateOf(vm.instanceLog(logTarget.id)) }
                var logPick by remember { mutableStateOf(false) }
                LaunchedEffect(logTarget.id) {
                    while (true) {
                        logText = vm.instanceLog(logTarget.id)
                        delay(1000)
                    }
                }
                SectionCard(
                    title = "实例日志 · ${logTarget.alias}",
                    trailing = {
                        Box {
                            OutlinedButton(
                                onClick = { logPick = true },
                                enabled = instances.size > 1,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            ) {
                                Text("切换实例 (${instances.size})", style = MaterialTheme.typography.bodySmall)
                            }
                            DropdownMenu(expanded = logPick, onDismissRequest = { logPick = false }) {
                                instances.forEach { i ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                (if (i.id == logTarget.id) "✓ " else "") + "${i.alias} · ${i.port}",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        },
                                        onClick = { logId = i.id; logPick = false },
                                    )
                                }
                            }
                        }
                    },
                ) {
                    Text(
                        logText.takeLast(6000).ifBlank { "暂无输出" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { copy(logText.takeLast(6000)) },
                            enabled = logText.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("复制日志") }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            var appLog by remember { mutableStateOf(io.locallm.app.engine.AppLog.read()) }
            LaunchedEffect(Unit) {
                while (true) {
                    appLog = io.locallm.app.engine.AppLog.read()
                    delay(1500)
                }
            }
            SectionCard(title = "运行/报错日志") {
                Text(
                    appLog.takeLast(6000).ifBlank { "暂无记录" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState()),
                )
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { copy(appLog) },
                        enabled = appLog.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("复制") }
                    OutlinedButton(
                        onClick = {
                            io.locallm.app.engine.AppLog.clear()
                            appLog = ""
                        },
                        enabled = appLog.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("清空") }
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        Surface(
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (gatewayStatus.running) {
                    Text(
                        "聚合入口 · http://${if (lan) ServerManager.lanIp() ?: "127.0.0.1" else "127.0.0.1"}:" +
                            "${gatewayStatus.port}/v1",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val anyActive = instances.any {
                        it.phase == ServerManager.Phase.RUNNING || it.phase == ServerManager.Phase.STARTING
                    }
                    Button(
                        onClick = { if (anyActive) vm.stopAllServers() else vm.startAllInstances() },
                        enabled = instances.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text(if (anyActive) "全部停止" else "全部启动") }
                }
            }
        }
    }
}

@Composable
private fun GatewayLogRow(e: LogEntry) {
    val ok = e.status in 200..299
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            fmt.format(Date(e.time)),
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            e.source,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(96.dp),
        )
        Text(
            "${e.method} ${e.path}" + if (e.model.isNotBlank()) " · ${e.model}" else "",
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${e.status} · ${e.ms}ms",
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun Endpoint(method: String, path: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MethodBadge(method)
        Spacer(Modifier.width(10.dp))
        Text(path, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}
