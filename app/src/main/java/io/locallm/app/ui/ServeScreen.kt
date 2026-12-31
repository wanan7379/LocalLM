package io.locallm.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import io.locallm.app.engine.ServerManager

@Composable
fun ServeScreen(vm: AppViewModel) {
    val instances by vm.instances.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    var lan by remember { mutableStateOf(ServerManager.lanEnabled()) }
    var key by remember { mutableStateOf(ServerManager.apiKey()) }
    var portText by remember { mutableStateOf("8080") }
    var gpu by remember { mutableStateOf(false) }
    var pickedModel by remember { mutableStateOf(models.firstOrNull()) }
    var showModels by remember { mutableStateOf(false) }
    val gpuOk = remember { vm.gpuAvailable() }
    val running = instances.count { it.running }

    val copy: (String) -> Unit = { v ->
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("locallm", v))
        vm.toast("已复制")
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "本地服务",
            "每个模型一个实例，可自定义端口；共 ${instances.size} 个实例",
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
                    label = { Text("端口（默认 8080，被占用会自动 +1）") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("GPU 加速（-ngl 99）", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (gpuOk) "已检测到 GPU 后端" else "当前内核为 CPU 版，开关不会生效；需要 Vulkan 版二进制",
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

            SectionCard(title = "分享给别人用") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("允许局域网访问", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (lan) "绑定 0.0.0.0，同网段设备可访问" else "仅本机 127.0.0.1 可访问",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = lan,
                        onCheckedChange = {
                            lan = it
                            ServerManager.setLan(it)
                        },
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
                    Text(
                        ip?.let { "局域网：http://$it:${instances.firstOrNull()?.port ?: 8080}/v1" }
                            ?: "未获取到局域网 IP（请连 Wi-Fi 或开热点）",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    "主机与密钥的改动要重启实例才生效。密钥只发给信任的人；明文 HTTP，别直接暴露公网。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "可用接口") {
                Endpoint("GET", "/v1/models")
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
                            val port = instances.firstOrNull()?.port ?: 8080
                            val host = if (lan) ServerManager.lanIp() ?: "127.0.0.1" else "127.0.0.1"
                            val alias = instances.firstOrNull()?.alias ?: "local"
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

            instances.firstOrNull { it.running }?.let { inst ->
                Spacer(Modifier.height(12.dp))
                SectionCard(title = "日志 · ${inst.alias}") {
                    Text(
                        vm.instanceLog(inst.id).takeLast(4000).ifBlank { "暂无输出" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        Surface(
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.stopAllServers() },
                    enabled = instances.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("全部停止") }
            }
        }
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
