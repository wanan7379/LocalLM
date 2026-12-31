package io.locallm.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.chat.ChatMsg
import io.locallm.app.chat.ChatSession
import io.locallm.app.engine.ServerManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatScreen(vm: AppViewModel) {
    val messages by vm.chat.collectAsStateWithLifecycle()
    val busy by vm.busyChat.collectAsStateWithLifecycle()
    val server by vm.server.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val currentId by vm.currentId.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var pendingImage by remember { mutableStateOf<Uri?>(null) }
    val listState = rememberLazyListState()

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { pendingImage = it }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    if (showSessions) {
        SessionList(
            sessions = sessions,
            currentId = currentId,
            onBack = { showSessions = false },
            onNew = { vm.newSession(); showSessions = false },
            onSelect = { vm.selectSession(it); showSessions = false },
            onDelete = { vm.deleteSession(it) },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("对话", style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    when (server.phase) {
                        ServerManager.Phase.RUNNING -> Pill("在线")
                        ServerManager.Phase.STARTING -> Pill("启动中", MaterialTheme.colorScheme.tertiary)
                        ServerManager.Phase.ERROR -> Pill("异常", MaterialTheme.colorScheme.error)
                        else -> Pill("未启动", MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            IconButton(onClick = { showSessions = true }) {
                Icon(Icons.Filled.FormatListBulleted, contentDescription = "会话列表")
            }
            IconButton(onClick = { vm.newSession() }) {
                Icon(Icons.Filled.Add, contentDescription = "新会话")
            }
            IconButton(onClick = { vm.clearSession() }) {
                Icon(Icons.Filled.DeleteSweep, contentDescription = "清空会话")
            }
        }

        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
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
                    modifier = Modifier.widthIn(max = 240.dp),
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
                        onClick = { vm.useModel(m.file); showModels = false },
                    )
                }
            }
        }

        if (messages.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                EmptyHint("💬", "开始一个新的对话", "模型完全跑在这台设备上，消息不会离开手机")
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
            items(messages) { m -> Bubble(m) }
        }

        pendingImage?.let { uri ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumb(uri, 44)
                Spacer(Modifier.width(8.dp))
                Text("已附加图片", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { pendingImage = null }) {
                    Icon(Icons.Filled.Delete, contentDescription = "移除图片")
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            IconButton(onClick = { pickImage.launch("image/*") }, enabled = !busy) {
                Icon(Icons.Filled.Image, contentDescription = "添加图片", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
                FilledIconButton(onClick = { vm.stopGenerating() }, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.Filled.Stop, contentDescription = "停止生成")
                }
            } else {
                FilledIconButton(
                    onClick = {
                        val t = input
                        val img = pendingImage
                        input = ""
                        pendingImage = null
                        vm.send(t, img)
                    },
                    enabled = input.isNotBlank() || pendingImage != null,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.Filled.ArrowUpward, contentDescription = "发送")
                }
            }
        }
    }
}

@Composable
private fun SessionList(
    sessions: List<ChatSession>,
    currentId: String?,
    onBack: () -> Unit,
    onNew: () -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
            Text("会话", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = onNew, shape = RoundedCornerShape(50)) { Text("新建") }
        }
        if (sessions.isEmpty()) {
            EmptyHint("🗂", "还没有会话", "点右上角“新建”开始一个新对话")
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(sessions) { s ->
                val selected = s.id == currentId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(s.id) }
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(8.dp).background(
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            CircleShape,
                        ),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.title.ifBlank { "新会话" },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "${s.messages.size} 条 · ${fmt.format(Date(s.updatedAt))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(s.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除会话", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMsg) {
    val isUser = m.role == "user"
    var thinkOpen by remember(m.reasoning) { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isUser) {
            Box(
                Modifier.size(26.dp)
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
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            border = if (isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(0.86f),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                m.imageUri?.let { uri ->
                    Thumb(Uri.parse(uri), 160)
                    Spacer(Modifier.height(8.dp))
                }

                if (m.reasoning.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { thinkOpen = !thinkOpen },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "思考过程 · ${m.reasoning.length} 字",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (thinkOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (thinkOpen) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            m.reasoning,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .heightIn(max = 220.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(8.dp),
                        )
                    }
                    if (m.content.isNotBlank()) Spacer(Modifier.height(8.dp))
                }

                if (m.content.isNotBlank() || m.reasoning.isBlank()) {
                    Text(
                        m.content.ifBlank { if (m.streaming) "思考中…" else "…" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun Thumb(uri: Uri, sizeDp: Int) {
    val ctx = LocalContext.current
    val bmp: Bitmap? = remember(uri, sizeDp) {
        try {
            val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            src?.let {
                val s = minOf(1f, sizeDp.toFloat() / maxOf(it.width, it.height))
                if (s < 1f) Bitmap.createScaledBitmap(it, (it.width * s).toInt(), (it.height * s).toInt(), true) else it
            }
        } catch (_: Exception) {
            null
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(10.dp)),
        )
    }
}
