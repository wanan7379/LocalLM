package io.locallm.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.engine.ServerManager

@Composable
fun ServeScreen(vm: AppViewModel) {
    val state by vm.server.collectAsStateWithLifecycle()
    val log by vm.serverLog.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    var lan by remember { mutableStateOf(ServerManager.lanEnabled()) }
    var key by remember { mutableStateOf(ServerManager.apiKey()) }
    val lanUrl = state.lanUrl ?: ServerManager.lanIp()?.let { "http://$it:${state.port}/v1" }

    val copy: (String) -> Unit = { v ->
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("locallm", v))
        vm.toast("已复制")
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "本地服务",
            if (lan) "局域网内共享，OpenAI 兼容接口" else "在本机提供 OpenAI 兼容接口",
            trailing = {
                when (state.phase) {
                    ServerManager.Phase.RUNNING -> Pill("运行中")
                    ServerManager.Phase.STARTING -> Pill("启动中", MaterialTheme.colorScheme.tertiary)
                    ServerManager.Phase.ERROR -> Pill("异常", MaterialTheme.colorScheme.error)
                    else -> Pill("已停止", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SectionCard(title = "服务地址") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.weight(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            ServerManager.baseUrl,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("baseUrl", ServerManager.baseUrl))
                            vm.toast("已复制地址")
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("复制") }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "模型：${state.modelName ?: active?.name ?: "未选择"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "分享给别人用") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("允许局域网访问", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (lan) "已绑定 0.0.0.0，同一 Wi-Fi 下的设备可用下方地址"
                            else "仅本机 127.0.0.1 可访问，别人连不上",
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
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            lanUrl ?: "未获取到局域网 IP（请连 Wi-Fi 或开热点）",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { lanUrl?.let(copy) },
                            enabled = lanUrl != null,
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("复制") }
                    }
                }

                Text(
                    "主机与密钥的改动要重启服务才生效。密钥请只发给信任的人，HTTP 明文传输，别直接暴露到公网。",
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
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "调用示例") {
                SelectionContainer {
                    Text(
                        buildString {
                            append("curl ${if (lan) lanUrl ?: ServerManager.baseUrl else ServerManager.baseUrl}/chat/completions \\\n")
                            append("  -H \"Content-Type: application/json\"")
                            if (key.isNotBlank()) append(" \\\n  -H \"Authorization: Bearer $key\"")
                            append(" \\\n  -d '{\"model\":\"local\",")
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

            Spacer(Modifier.height(12.dp))
            LogBox(log, Modifier.height(200.dp))
            Spacer(Modifier.height(16.dp))
        }

        Surface(
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.startServer() },
                    enabled = state.phase == ServerManager.Phase.STOPPED || state.phase == ServerManager.Phase.ERROR,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("启动服务") }
                OutlinedButton(
                    onClick = { vm.stopServer() },
                    enabled = state.phase != ServerManager.Phase.STOPPED,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("停止") }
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
