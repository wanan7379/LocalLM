package io.locallm.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.chat.ChatMsg
import io.locallm.app.chat.ChatSession
import io.locallm.app.engine.ChatParams
import io.locallm.app.engine.ServerManager
import io.locallm.app.media.AudioCapture
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatScreen(vm: AppViewModel) {
    val messages by vm.chat.collectAsStateWithLifecycle()
    val busy by vm.busyChat.collectAsStateWithLifecycle()
    val server by vm.instances.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val currentId by vm.currentId.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val expandedSet by vm.expanded.collectAsStateWithLifecycle()
    val chatModels by vm.chatModels.collectAsStateWithLifecycle()
    val chatModel by vm.chatModel.collectAsStateWithLifecycle()

    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAttach by remember { mutableStateOf(false) }
    var images by remember { mutableStateOf(listOf<Uri>()) }
    var video by remember { mutableStateOf<Uri?>(null) }
    var audio by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recSecs by remember { mutableStateOf(0) }
    val listState = rememberLazyListState()

    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        images = (images + (uris ?: emptyList())).take(9)
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        u?.let { video = it }
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        u?.let { uri -> vm.prepareAudio(uri) { f -> audio = f } }
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            recording = AudioCapture.start(ctx)
            recSecs = 0
        } else {
            vm.toastPublic("需要录音权限才能使用语音")
        }
    }

    val startRecord = {
        val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) {
            recording = AudioCapture.start(ctx)
            recSecs = 0
        } else {
            micPerm.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val stopRecord = {
        recording = false
        val f = AudioCapture.stop(ctx)
        if (f != null) {
            audio = f
            // 转写成功后文本已经填进输入框，wav 不再随消息发出去（纯文本模型收到音频会 400）
            vm.transcribe(f) { text ->
                input = if (input.isBlank()) text else input + text
                audio = null
            }
        } else {
            vm.toastPublic("录音失败，请重试")
        }
    }

    LaunchedEffect(recording) {
        while (recording) {
            delay(200)
            recSecs = ((System.currentTimeMillis() - AudioCapture.startedAt) / 1000).toInt()
        }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    if (showSettings) {
        ChatSettings(onBack = { showSettings = false })
        return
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
                    val running = server.count { it.running }
                    when {
                        running > 0 -> Pill("在线 · $running")
                        server.any { it.phase == ServerManager.Phase.STARTING } ->
                            Pill("启动中", MaterialTheme.colorScheme.tertiary)
                        server.any { it.phase == ServerManager.Phase.ERROR } ->
                            Pill("异常", MaterialTheme.colorScheme.error)
                        else -> Pill("未启动", MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            IconButton(onClick = { showSettings = true }) {
                Icon(Icons.Filled.Settings, contentDescription = "对话参数")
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

        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
            OutlinedButton(
                onClick = { showModels = true },
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    "模型 · " + when {
                        chatModel.isBlank() || chatModel == "local" -> "聚合接口（自动路由）"
                        else -> chatModel
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 240.dp),
                )
            }
            DropdownMenu(expanded = showModels, onDismissRequest = { showModels = false }) {
                // 只列两种：聚合接口（网关自动路由）与运行中的基座对话模型；
                // mmproj 视觉投影、whisper 的 .bin 永远不进这个列表
                DropdownMenuItem(
                    text = {
                        Text(
                            (if (chatModel.isBlank() || chatModel == "local") "✓ " else "") + "聚合接口（自动路由）",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    onClick = { vm.selectChatModel("local"); showModels = false },
                )
                if (chatModels.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("运行中的基座模型", style = MaterialTheme.typography.labelSmall) },
                        onClick = {},
                        enabled = false,
                    )
                    chatModels.filter { it != "local" }.forEach { id ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    (if (chatModel == id) "✓ " else "") + id,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            onClick = { vm.selectChatModel(id); showModels = false },
                        )
                    }
                } else {
                    DropdownMenuItem(
                        text = { Text("还没有运行中的基座模型，去「服务」页启动一个", style = MaterialTheme.typography.labelSmall) },
                        onClick = { showModels = false },
                        enabled = false,
                    )
                }
            }
            }
            var search by remember { mutableStateOf(ChatParams.webSearch()) }
            FilterChip(
                selected = search,
                onClick = {
                    search = !search
                    vm.setWebSearch(search)
                    vm.toast(if (search) "思考时会先联网搜资料再回答" else "已关闭联网补充")
                },
                label = { Text(if (search) "联网补充：开" else "联网补充：关", style = MaterialTheme.typography.bodySmall) },
            )
        }

        if (messages.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                EmptyHint("💬", "开始一个新的对话", "支持图片、视频、语音；模型完全跑在这台设备上")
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
            items(messages) { m ->
                Bubble(
                    m = m,
                    expanded = m.id in expandedSet,
                    onToggle = { vm.toggleReasoning(m.id) },
                )
            }
        }

        if (images.isNotEmpty() || video != null || audio != null || transcribing) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                images.take(4).forEach { uri -> Thumb(uri, 44) }
                if (images.size > 4) Text("+${images.size - 4}", style = MaterialTheme.typography.bodySmall)
                if (video != null) {
                    Chip("视频 · 4 帧") { video = null }
                }
                if (audio != null) {
                    Chip(if (transcribing) "转写中…" else "语音") { audio = null }
                }
                Spacer(Modifier.weight(1f))
                if (images.isNotEmpty() || video != null || audio != null) {
                    IconButton(onClick = { images = emptyList(); video = null; audio = null }) {
                        Icon(Icons.Filled.Delete, contentDescription = "清除附件", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box {
                IconButton(onClick = { showAttach = true }, enabled = !busy && !recording) {
                    Icon(Icons.Filled.AttachFile, contentDescription = "附件", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = showAttach, onDismissRequest = { showAttach = false }) {
                    DropdownMenuItem(
                        text = { Text("图片") },
                        leadingIcon = { Icon(Icons.Filled.Image, null) },
                        onClick = { showAttach = false; pickImages.launch("image/*") },
                    )
                    DropdownMenuItem(
                        text = { Text("视频（抽 4 帧）") },
                        leadingIcon = { Icon(Icons.Filled.Movie, null) },
                        onClick = { showAttach = false; pickVideo.launch("video/*") },
                    )
                    DropdownMenuItem(
                        text = { Text("音频文件") },
                        leadingIcon = { Icon(Icons.Filled.VolumeUp, null) },
                        onClick = { showAttach = false; pickAudio.launch("audio/*") },
                    )
                }
            }

            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (recording) "录音中 ${recSecs}s…" else "输入消息…") },
                maxLines = 4,
                enabled = !recording,
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
            Spacer(Modifier.width(8.dp))

            when {
                recording -> FilledIconButton(
                    onClick = { stopRecord() },
                    modifier = Modifier.size(52.dp),
                    colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = "结束录音")
                }
                busy -> FilledIconButton(onClick = { vm.stopGenerating() }, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.Filled.Stop, contentDescription = "停止生成")
                }
                input.isBlank() && images.isEmpty() && video == null && audio == null -> FilledIconButton(
                    onClick = { startRecord() },
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = "语音输入")
                }
                else -> FilledIconButton(
                    onClick = {
                        val t = input
                        val imgs = images
                        val v = video
                        val a = audio
                        input = ""
                        images = emptyList()
                        video = null
                        audio = null
                        vm.send(t, imgs, v, a)
                    },
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.Filled.ArrowUpward, contentDescription = "发送")
                }
            }
        }
    }
}

@Composable
private fun ParamField(label: String, hint: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        label = { Text("$label · $hint", style = MaterialTheme.typography.bodySmall) },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
    )
}

/** 对话参数设置页：作用于聚合接口模型的下一次请求，改完立即生效 */
@Composable
private fun ChatSettings(onBack: () -> Unit) {
    var reset by remember { mutableStateOf(0) }
    var tempText by remember(reset) { mutableStateOf(ChatParams.temperature().toString()) }
    var maxText by remember(reset) { mutableStateOf(ChatParams.maxTokens().toString()) }
    var topPText by remember(reset) { mutableStateOf(ChatParams.topP().toString()) }
    var topKText by remember(reset) { mutableStateOf(ChatParams.topK().toString()) }
    var minPText by remember(reset) { mutableStateOf(ChatParams.minP().toString()) }
    var penaltyText by remember(reset) { mutableStateOf(ChatParams.repeatPenalty().toString()) }
    var seedText by remember(reset) { mutableStateOf(ChatParams.seed().toString()) }
    var thinking by remember(reset) { mutableStateOf(ChatParams.thinking()) }
    var search by remember(reset) { mutableStateOf(ChatParams.webSearch()) }
    var mode by remember(reset) { mutableStateOf(ChatParams.searchMode()) }
    var roundsText by remember(reset) { mutableStateOf(ChatParams.searchRounds().toString()) }
    var resultsText by remember(reset) { mutableStateOf(ChatParams.searchResults().toString()) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
            Column(Modifier.weight(1f)) {
                Text("对话参数", style = MaterialTheme.typography.titleLarge)
                Text(
                    ChatParams.summary(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = {
                    ChatParams.reset()
                    reset++
                },
                shape = RoundedCornerShape(10.dp),
            ) { Text("恢复默认") }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SectionCard(title = "采样") {
                ParamField("temperature", "0~2，越大越发散", tempText) { v ->
                    tempText = v
                    v.toDoubleOrNull()?.takeIf { it in 0.0..2.0 }?.let { ChatParams.setTemperature(it) }
                }
                ParamField("max_tokens", "单次最多生成多少 token", maxText) { v ->
                    maxText = v
                    v.toIntOrNull()?.takeIf { it in 64..32768 }?.let { ChatParams.setMaxTokens(it) }
                }
                ParamField("top_p", "0~1，核采样累积概率", topPText) { v ->
                    topPText = v
                    v.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let { ChatParams.setTopP(it) }
                }
                ParamField("top_k", "0 表示关闭", topKText) { v ->
                    topKText = v
                    v.toIntOrNull()?.takeIf { it in 0..200 }?.let { ChatParams.setTopK(it) }
                }
                ParamField("min_p", "0~1，低于该概率的候选直接丢弃", minPText) { v ->
                    minPText = v
                    v.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let { ChatParams.setMinP(it) }
                }
                ParamField("repeat_penalty", "0.5~2，越大越不重复", penaltyText) { v ->
                    penaltyText = v
                    v.toDoubleOrNull()?.takeIf { it in 0.5..2.0 }?.let { ChatParams.setRepeatPenalty(it) }
                }
                ParamField("seed", "-1 表示每次随机", seedText) { v ->
                    seedText = v
                    v.toIntOrNull()?.let { ChatParams.setSeed(it) }
                }
            }
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "思考与联网") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("思考链路", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "打开后模型先输出思考过程（可展开查看），再给答案",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = thinking,
                        onCheckedChange = {
                            thinking = it
                            ChatParams.setThinking(it)
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("思考时搜索网络资料补充", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "请求带 web_search=true，网关先补资料再让模型作答；「边想边搜」由模型自己出检索词，可分多轮",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = search,
                        onCheckedChange = {
                            search = it
                            ChatParams.setWebSearch(it)
                        },
                    )
                }
                if (search) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("pre" to "先搜一次", "think" to "边想边搜").forEach { (value, label) ->
                            FilterChip(
                                selected = mode == value,
                                onClick = {
                                    mode = value
                                    ChatParams.setSearchMode(value)
                                },
                                label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                            )
                        }
                    }
                    ParamField("web_search_rounds", "边想边搜最多几轮（1~5）", roundsText) { v ->
                        roundsText = v
                        v.toIntOrNull()?.takeIf { it in 1..5 }?.let { ChatParams.setSearchRounds(it) }
                    }
                    ParamField("web_search_results", "每次取几条资料（1~8）", resultsText) { v ->
                        resultsText = v
                        v.toIntOrNull()?.takeIf { it in 1..8 }?.let { ChatParams.setSearchResults(it) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "说明") {
                Text(
                    "参数存在本地，重启后保留；外部客户端走聚合接口时可以自己带这些字段，" +
                        "网关只补缺失的思考开关，不会覆盖调用方显式传入的值。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Chip(text: String, onRemove: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, end = 2.dp)) {
            Text(text, style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = onRemove, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "移除", modifier = Modifier.size(14.dp))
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
private fun Bubble(m: ChatMsg, expanded: Boolean, onToggle: () -> Unit) {
    val isUser = m.role == "user"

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
                if (m.images.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        m.images.take(6).forEach { Thumb(Uri.parse(it), 96) }
                        if (m.images.size > 6) {
                            Text("+${m.images.size - 6}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (m.audioUri != null) {
                    Text(
                        "🎤 语音消息",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                }

                if (m.reasoning.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggle() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "思考过程 · ${m.reasoning.length} 字",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (expanded) {
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(8.dp),
                                )
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp),
                        ) {
                            MarkdownText(
                                m.reasoning,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (m.content.isNotBlank()) Spacer(Modifier.height(8.dp))
                }

                if (m.content.isNotBlank() || m.reasoning.isBlank()) {
                    val shown = m.content.ifBlank { if (m.streaming) "思考中…" else "…" }
                    if (isUser) {
                        Text(
                            shown,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    } else {
                        MarkdownText(shown)
                    }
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
