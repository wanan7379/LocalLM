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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "本地服务",
            "在 127.0.0.1 上提供 OpenAI 兼容接口",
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
                        """
curl ${ServerManager.baseUrl}/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"local",
       "messages":[{"role":"user",
                    "content":"你好"}]}'
                        """.trimIndent(),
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
