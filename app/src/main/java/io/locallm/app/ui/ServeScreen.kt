package io.locallm.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
        ScreenHeader("OpenAI 兼容服务", "在本机 127.0.0.1 上提供 /v1 接口，可直接被其他 App 或局域网代理调用")

        KvRow("状态", state.phase.name)
        KvRow("模型", state.modelName ?: active?.name ?: "未选择")
        KvRow("地址", ServerManager.baseUrl)
        state.message?.let { KvRow("提示", it) }

        Row(Modifier.fillMaxWidth().padding(16.dp)) {
            Button(
                onClick = { vm.startServer() },
                enabled = state.phase == ServerManager.Phase.STOPPED || state.phase == ServerManager.Phase.ERROR,
                modifier = Modifier.weight(1f),
            ) { Text("启动服务") }
            OutlinedButton(
                onClick = { vm.stopServer() },
                enabled = state.phase != ServerManager.Phase.STOPPED,
                modifier = Modifier.padding(start = 8.dp),
            ) { Text("停止") }
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("baseUrl", ServerManager.baseUrl))
                vm.toast("已复制地址")
            }) { Text("复制") }
        }

        Column(Modifier.padding(horizontal = 16.dp)) {
            Text("可用接口", style = MaterialTheme.typography.titleSmall)
            Text(
                "GET  /v1/models\nPOST /v1/chat/completions\nPOST /v1/completions\nPOST /v1/embeddings",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            Text("调用示例", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            SelectionContainer {
                Text(
                    """
curl ${ServerManager.baseUrl}/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"local","messages":[{"role":"user","content":"你好"}]}'
                    """.trimIndent(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        }

        LogBox(log, Modifier.weight(1f).padding(16.dp))
    }
}
