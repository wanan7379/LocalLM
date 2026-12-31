package io.locallm.app.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.engine.ServerManager

@Composable
fun ChatScreen(vm: AppViewModel) {
    val messages by vm.chat.collectAsStateWithLifecycle()
    val busy by vm.busyChat.collectAsStateWithLifecycle()
    val server by vm.server.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }
    val models by vm.models.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "对话",
            trailing = {
                when (server.phase) {
                    ServerManager.Phase.RUNNING -> Pill("在线")
                    ServerManager.Phase.STARTING -> Pill("启动中", MaterialTheme.colorScheme.tertiary)
                    ServerManager.Phase.ERROR -> Pill("异常", MaterialTheme.colorScheme.error)
                    else -> Pill("未启动", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )

        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            OutlinedButton(
                onClick = { showModels = true },
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    "模型 · " + (active?.name ?: "未选择"),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 250.dp),
                )
            }
            DropdownMenu(expanded = showModels, onDismissRequest = { showModels = false }) {
                if (models.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("还没有模型，去“模型”页下载") },
                        onClick = { showModels = false },
                    )
                }
                models.forEach { m ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                (if (active?.name == m.name) "✓ " else "") + m.name,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        onClick = {
                            vm.useModel(m.file)
                            showModels = false
                        },
                    )
                }
            }
        }

        if (messages.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                EmptyHint("💬", "开始在本地对话", "模型完全跑在这台设备上，消息不会离开手机")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { vm.send("用三句话介绍一下你自己") }, label = { Text("介绍一下你自己") })
                    AssistChip(onClick = { vm.send("把刚才训练的资料总结成要点") }, label = { Text("总结训练资料") })
                }
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(messages) { m -> Bubble(m.role == "user", m.content.ifBlank { "…" }) }
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("输入消息…") },
                maxLines = 4,
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
            Spacer(Modifier.width(8.dp))
            if (busy) {
                FilledIconButton(
                    onClick = { vm.stopGenerating() },
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = "停止生成")
                }
            } else {
                FilledIconButton(
                    onClick = {
                        val t = input
                        input = ""
                        vm.send(t)
                    },
                    enabled = input.isNotBlank(),
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.Filled.ArrowUpward, contentDescription = "发送")
                }
            }
        }
    }
}

@Composable
private fun Bubble(isUser: Boolean, text: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isUser) {
            Box(
                Modifier
                    .size(26.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("AI", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(8.dp))
        }
        Surface(
            shape = RoundedCornerShape(
                topStart = if (isUser) 18.dp else 6.dp,
                topEnd = if (isUser) 6.dp else 18.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp,
            ),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
            border = if (isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(0.86f),
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}
