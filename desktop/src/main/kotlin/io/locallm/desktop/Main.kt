package io.locallm.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.SwingUtilities

private val Mint = Color(0xFF0B7A57)
private val MintSoft = Color(0xFFD6F2E4)
private val Bg = Color(0xFFF5F7F3)
private val Card = Color(0xFFFBFCFA)
private val Line = Color(0xFFDDE3DA)
private val Dim = Color(0xFF6B7B74)
private val Lavender = Color(0xFFE7E0F5)

private val Scheme = lightColorScheme(
    primary = Mint,
    onPrimary = Color.White,
    primaryContainer = MintSoft,
    onPrimaryContainer = Color(0xFF063C2C),
    secondaryContainer = Lavender,
    onSecondaryContainer = Color(0xFF2C2350),
    background = Bg,
    onBackground = Color(0xFF16211C),
    surface = Card,
    onSurface = Color(0xFF16211C),
    surfaceVariant = Color(0xFFEDF1EA),
    onSurfaceVariant = Dim,
    outline = Line,
    outlineVariant = Line,
    error = Color(0xFFB3261E),
)

private const val SYSTEM_PROMPT = "你是一个运行在用户电脑本地的助手，回答简洁准确，代码用 Markdown 代码块。"

private data class Msg(
    val id: Long,
    val role: String,
    val content: String = "",
    val reasoning: String = "",
    val streaming: Boolean = false,
)

private var idSeq = 0L
private fun nextId() = ++idSeq

private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

fun main() = application {
    val scope = rememberCoroutineScope()

    // ---- 全局状态 ----
    val msgs = remember { mutableStateListOf<Msg>() }
    val expanded = remember { mutableStateMapOf<Long, Boolean>() }
    var tab by remember { mutableStateOf(0) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    var models by remember { mutableStateOf(Engine.models()) }
    var whisps by remember { mutableStateOf(Engine.whisperModels()) }
    var active by remember { mutableStateOf(models.firstOrNull()) }

    var serverPhase by remember { mutableStateOf("已停止") }
    val serverLog = remember { mutableStateListOf<String>() }
    var lan by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf("8080") }
    var gpu by remember { mutableStateOf(false) }
    var gpuOk by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val ok = withContext(Dispatchers.IO) { Engine.gpuAvailable() }
        gpuOk = ok
        if (ok) gpu = true
    }

    var dlText by remember { mutableStateOf<String?>(null) }
    var urls by remember { mutableStateOf("") }
    var trainLog by remember { mutableStateOf("") }
    var training by remember { mutableStateOf(false) }
    var trainBase by remember { mutableStateOf<File?>(null) }

    fun refreshModels() {
        models = Engine.models()
        whisps = Engine.whisperModels()
        if (active == null || !active!!.exists()) active = models.firstOrNull()
    }

    fun addMsg(m: Msg) {
        msgs.add(m)
    }

    fun updateLast(content: String, reasoning: String) {
        val last = msgs.lastOrNull() ?: return
        val i = msgs.indexOf(last)
        if (i >= 0) msgs[i] = last.copy(content = content, reasoning = reasoning)
    }

    fun finishLast(err: String? = null) {
        val last = msgs.lastOrNull() ?: return
        val i = msgs.indexOf(last)
        if (i < 0) return
        msgs[i] = if (err != null) {
            last.copy(content = if (last.content.isBlank()) "⚠️ $err" else last.content, streaming = false)
        } else {
            last.copy(
                content = last.content.ifBlank { "（模型没有返回内容）" },
                streaming = false,
            )
        }
    }

    fun send(text: String) {
        if (busy || text.isBlank()) return
        if (active == null) {
            addMsg(Msg(nextId(), "assistant", "还没有模型，请先到「模型」页下载或导入 gguf"))
            return
        }
        addMsg(Msg(nextId(), "user", text))
        addMsg(Msg(nextId(), "assistant", streaming = true))
        input = ""
        busy = true
        val history = msgs.dropLast(2).filter { !it.streaming }.takeLast(10)
            .map { Turn(it.role, it.content) }

        scope.launch(Dispatchers.IO) {
            val tb = StringBuilder()
            val rb = StringBuilder()
            Engine.chat(
                listOf(Turn("system", SYSTEM_PROMPT)) + history + Turn("user", text),
                onReasoning = { r ->
                    rb.append(r)
                    ui { updateLast(tb.toString(), rb.toString()) }
                },
                onText = { c ->
                    tb.append(c)
                    ui { updateLast(tb.toString(), rb.toString()) }
                },
                onError = { e -> ui { finishLast(e) } },
            )
            ui {
                if (msgs.lastOrNull()?.streaming == true) finishLast()
                busy = false
            }
        }
    }

    Window(
        onCloseRequest = {
            Engine.stopServer()
            exitApplication()
        },
        title = "LocalLM ${Engine.VERSION} · 本地模型",
    ) {
        MaterialTheme(colorScheme = Scheme) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Row(Modifier.fillMaxSize()) {
                    // 左侧导航
                    Column(
                        Modifier
                            .width(196.dp)
                            .fillMaxHeight()
                            .background(Card)
                            .padding(vertical = 18.dp),
                    ) {
                        Text(
                            "LocalLM",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Mint,
                            modifier = Modifier.padding(start = 20.dp, bottom = 4.dp),
                        )
                        Text(
                            "版本 ${Engine.VERSION} · 设备内推理",
                            style = MaterialTheme.typography.bodySmall,
                            color = Dim,
                            modifier = Modifier.padding(start = 20.dp, bottom = 18.dp),
                        )
                        listOf("对话", "训练", "服务", "模型").forEachIndexed { i, label ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .background(
                                        if (tab == i) Lavender else Color.Transparent,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable { tab = i }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (serverPhase == "运行中") "服务 · ${Engine.baseUrl}"
                            else "服务未启动",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (serverPhase == "运行中") Mint else Dim,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }

                    Divider(color = Line)

                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        when (tab) {
                            0 -> ChatPane(
                                msgs = msgs,
                                expanded = expanded,
                                input = input,
                                busy = busy,
                                modelName = active?.name ?: "未选择模型",
                                onInput = { input = it },
                                onSend = { send(it) },
                                onStop = { /* 单次请求阻塞，暂无中断 */ },
                            )

                            1 -> TrainPane(
                                urls = urls,
                                onUrls = { urls = it },
                                log = trainLog,
                                busy = training,
                                baseName = (trainBase ?: active)?.name ?: "未选择基座",
                                bases = models,
                                onPickBase = { trainBase = it },
                                onStart = {
                                    val base = trainBase ?: active
                                    if (base == null) {
                                        trainLog = "请先选择基座模型"
                                    } else if (urls.isBlank()) {
                                        trainLog = "请先填入链接"
                                    } else {
                                        training = true
                                        trainLog = "抓取中…"
                                        scope.launch(Dispatchers.IO) {
                                            runCatching {
                                                val corpus = Corpus.build(urls)
                                                ui { trainLog = "语料 ${corpus.length()} 字节，开始训练…" }
                                                val out = File(Engine.modelsDir, "trained-${System.currentTimeMillis()}.gguf")
                                                Engine.finetune(base, corpus, out, 4) { line ->
                                                    ui { trainLog = (trainLog + "\n" + line).takeLast(6000) }
                                                }
                                                ui {
                                                    trainLog += "\n训练结束，产物：${out.name}"
                                                    refreshModels()
                                                    training = false
                                                }
                                            }.onFailure { e ->
                                                ui {
                                                    trainLog += "\n失败：${e.message}"
                                                    training = false
                                                }
                                            }
                                        }
                                    }
                                },
                            )

                            2 -> ServePane(
                                phase = serverPhase,
                                log = serverLog,
                                modelName = active?.name ?: "未选择模型",
                                lan = lan,
                                onLan = {
                                    lan = it
                                    // 对外开放自动补一个 Key，避免裸奔
                                    if (it && apiKey.isBlank()) apiKey = generateKey()
                                },
                                apiKey = apiKey,
                                onApiKey = { apiKey = it },
                                portText = portText,
                                onPort = { portText = it },
                                gpu = gpu,
                                onGpu = { gpu = it },
                                gpuOk = gpuOk,
                                onGenerate = { apiKey = generateKey() },
                                onStart = {
                                    val m = active
                                    if (m == null) {
                                        serverLog.add("请先选择模型")
                                    } else {
                                        serverPhase = "启动中"
                                        serverLog.clear()
                                        Engine.port = portText.toIntOrNull() ?: 8080
                                        Engine.startServer(
                                            m,
                                            alias = Engine.shortName(m),
                                            gpu = gpu,
                                            ctxSize = 4096,
                                            threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 12),
                                            lan = lan,
                                            key = apiKey,
                                            onLog = { line -> ui { serverLog.add(line) } },
                                            onExit = { code ->
                                                ui {
                                                    serverPhase = if (code == 0) "已停止" else "异常($code)"
                                                }
                                            },
                                        )
                                        scope.launch(Dispatchers.IO) {
                                            repeat(120) {
                                                if (Engine.healthy()) {
                                                    ui { serverPhase = "运行中" }
                                                    return@launch
                                                }
                                                Thread.sleep(700)
                                            }
                                            ui { serverPhase = "启动超时" }
                                        }
                                    }
                                },
                                onStop = {
                                    Engine.stopServer()
                                    serverPhase = "已停止"
                                },
                            )

                            else -> ModelsPane(
                                models = models,
                                active = active,
                                whisper = whisps,
                                dlText = dlText,
                                onUse = { active = it },
                                onDelete = { f ->
                                    Engine.modelsDir.resolve(f.name).delete()
                                    refreshModels()
                                },
                                onDownload = { url ->
                                    dlText = "下载中…"
                                    scope.launch(Dispatchers.IO) {
                                        runCatching {
                                            val name = url.substringBefore('?').substringAfterLast('/')
                                                .ifBlank { "model-${System.currentTimeMillis()}.gguf" }
                                            val dest = File(Engine.modelsDir, if (name.endsWith(".gguf") || name.endsWith(".bin")) name else "$name.gguf")
                                            Engine.download(url, dest) { got, total ->
                                                ui {
                                                    dlText = if (total > 0) {
                                                        "下载中 ${got / 1048576}MB / ${total / 1048576}MB · ${got * 100 / total}%"
                                                    } else "下载中 ${got / 1048576}MB"
                                                }
                                            }
                                            ui {
                                                dlText = "完成：${dest.name}"
                                                refreshModels()
                                                if (dest.name.endsWith(".gguf") && active == null) active = dest
                                            }
                                        }.onFailure { e -> ui { dlText = "失败：${e.message}" } }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(title: String, subtitle: String, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 26.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Dim)
        }
        trailing?.invoke()
    }
}

@Composable
private fun Pill(text: String, color: Color = Mint) {
    Surface(color = color.copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
        Text(
            "● $text",
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun CardBox(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Card,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
            }
            content()
        }
    }
}

typealias ColumnScope = androidx.compose.foundation.layout.ColumnScope

@Composable
private fun ColumnScope.ChatPane(
    msgs: List<Msg>,
    expanded: MutableMap<Long, Boolean>,
    input: String,
    busy: Boolean,
    modelName: String,
    onInput: (String) -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(msgs.size, msgs.lastOrNull()?.content) {
        if (msgs.isNotEmpty()) listState.scrollToItem(msgs.lastIndex)
    }
    PaneHeader("对话", "模型 · $modelName", trailing = { Pill(if (busy) "生成中" else "就绪") })
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(msgs) { m -> Bubble(m, expanded[m.id] == true) { expanded[m.id] = !(expanded[m.id] ?: false) } }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 18.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = onInput,
            modifier = Modifier.weight(1f),
            placeholder = { Text("输入消息，Enter 发送…") },
            maxLines = 4,
            shape = RoundedCornerShape(16.dp),
        )
        Spacer(Modifier.width(10.dp))
        Button(
            onClick = { onSend(input) },
            enabled = !busy && input.isNotBlank(),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.height(52.dp),
        ) { Text(if (busy) "生成中" else "发送") }
    }
}

@Composable
private fun Bubble(m: Msg, expanded: Boolean, onToggle: () -> Unit) {
    val isUser = m.role == "user"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isUser) {
            Box(
                Modifier.size(26.dp).background(MintSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("AI", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Mint)
            }
            Spacer(Modifier.width(8.dp))
        }
        Surface(
            shape = RoundedCornerShape(
                topStart = if (isUser) 16.dp else 6.dp,
                topEnd = if (isUser) 6.dp else 16.dp,
                bottomStart = 16.dp,
                bottomEnd = 16.dp,
            ),
            color = if (isUser) MintSoft else Card,
            border = if (isUser) null else androidx.compose.foundation.BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth(0.82f),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (m.reasoning.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggle() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "思考过程 · ${m.reasoning.length} 字",
                            style = MaterialTheme.typography.labelSmall,
                            color = Dim,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (expanded) "收起" else "展开", style = MaterialTheme.typography.labelSmall, color = Mint)
                    }
                    if (expanded) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                                .heightIn(max = 220.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp),
                        ) {
                            MarkdownText(m.reasoning, color = Dim)
                        }
                    }
                    if (m.content.isNotBlank()) Spacer(Modifier.height(8.dp))
                }
                when {
                    m.content.isNotBlank() -> if (isUser) {
                        Text(m.content, style = MaterialTheme.typography.bodyMedium)
                    } else {
                        MarkdownText(m.content)
                    }
                    m.streaming -> Text("思考中…", style = MaterialTheme.typography.bodyMedium, color = Dim)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.TrainPane(
    urls: String,
    onUrls: (String) -> Unit,
    log: String,
    busy: Boolean,
    baseName: String,
    bases: List<File>,
    onPickBase: (File) -> Unit,
    onStart: () -> Unit,
) {
    var showBases by remember { mutableStateOf(false) }
    PaneHeader("训练", "抓取链接内容，在本机微调当前基座", trailing = { Pill(if (busy) "训练中" else "空闲", if (busy) Color(0xFFB26B00) else Mint) })
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        CardBox("训练数据源") {
            OutlinedTextField(
                value = urls,
                onValueChange = onUrls,
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                placeholder = { Text("每行一个链接\nhttps://example.com/doc1") },
                shape = RoundedCornerShape(12.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        CardBox("基座") {
            Box {
                OutlinedButton(onClick = { showBases = true }, shape = RoundedCornerShape(10.dp)) {
                    Text(baseName, color = Mint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = showBases, onDismissRequest = { showBases = false }) {
                    if (bases.isEmpty()) {
                        DropdownMenuItem(text = { Text("还没有模型，先去「模型」页下载") }, onClick = { showBases = false })
                    }
                    bases.forEach { f ->
                        DropdownMenuItem(
                            text = { Text(f.name, style = MaterialTheme.typography.bodySmall) },
                            onClick = { onPickBase(f); showBases = false },
                        )
                    }
                }
            }
            Text("训练器：${Engine.bin("llama-finetune").name}", style = MaterialTheme.typography.bodySmall, color = Dim)
        }
        Spacer(Modifier.height(12.dp))
        CardBox("日志") {
            Text(
                log.ifBlank { "等待开始" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(14.dp))
        Button(onClick = onStart, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("开始训练") }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ColumnScope.ServePane(
    phase: String,
    log: List<String>,
    modelName: String,
    lan: Boolean,
    onLan: (Boolean) -> Unit,
    apiKey: String,
    onApiKey: (String) -> Unit,
    portText: String,
    onPort: (String) -> Unit,
    gpu: Boolean,
    onGpu: (Boolean) -> Unit,
    gpuOk: Boolean,
    onGenerate: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    PaneHeader(
        "本地服务",
        "OpenAI 兼容接口，可分享给同一局域网的设备",
        trailing = {
            Pill(
                phase,
                when (phase) {
                    "运行中" -> Mint
                    "启动中" -> Color(0xFFB26B00)
                    "已停止" -> Dim
                    else -> MaterialTheme.colorScheme.error
                },
            )
        },
    )
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        CardBox("服务地址") {
            Text(Engine.baseUrl, fontFamily = FontFamily.Monospace, color = Mint, fontSize = 12.sp)
            Text("模型：$modelName", style = MaterialTheme.typography.bodySmall, color = Dim)
            if (lan) {
                val ip = Engine.lanIp()
                Text(
                    "局域网：http://${ip ?: "无 Wi-Fi"}:${Engine.port}/v1",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("运行参数") {
            OutlinedTextField(
                value = portText,
                onValueChange = { onPort(it.filter { c -> c.isDigit() }.take(5)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("端口") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                maxLines = 1,
            )
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GPU 加速（Vulkan，-ngl 99）", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (gpuOk) "已检测到 Vulkan 设备，默认开启；启动失败会自动回退 CPU"
                        else "当前 llama-server 没有 GPU 后端（仅 CPU），开关不可用",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (gpuOk) Mint else Dim,
                    )
                }
                Switch(checked = gpu, onCheckedChange = onGpu, enabled = gpuOk)
            }
            Text(
                "改动端口后需重启服务；模型名会简化为 " + (Engine.models().firstOrNull()?.let { Engine.shortName(it) } ?: "local"),
                style = MaterialTheme.typography.bodySmall,
                color = Dim,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        CardBox("访问控制") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("允许局域网访问", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (lan) "绑定 0.0.0.0，同网段设备可访问" else "仅本机 127.0.0.1 可访问",
                        style = MaterialTheme.typography.bodySmall,
                        color = Dim,
                    )
                }
                Switch(checked = lan, onCheckedChange = onLan)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = onApiKey,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API Key（留空则不鉴权）") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                maxLines = 1,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onGenerate, shape = RoundedCornerShape(10.dp)) { Text("生成密钥") }
                OutlinedButton(
                    onClick = {
                        java.awt.Toolkit.getDefaultToolkit().systemClipboard
                            .setContents(java.awt.datatransfer.StringSelection(apiKey), null)
                    },
                    enabled = apiKey.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                ) { Text("复制") }
            }
            Text(
                "密钥只在开启局域网（绑定 0.0.0.0）时生效；本机 127.0.0.1 访问不需要，/v1/models 可直接取。HTTP 明文，只在内网使用。" +
                    "公网调试请在路由器把端口转发到本机，或用 cloudflared / frp / ssh -R 建隧道，并保留 API Key。",
                style = MaterialTheme.typography.bodySmall,
                color = Dim,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        CardBox("可用接口") {
            listOf("/v1/models", "/v1/chat/completions", "/v1/completions", "/v1/embeddings", "/v1/audio/transcriptions").forEach {
                Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(vertical = 3.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        UpdateCard()
        Spacer(Modifier.height(12.dp))
        CardBox("日志") {
            Text(
                log.takeLast(80).joinToString("\n").ifBlank { "等待启动" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(12.dp))
        CardBox("运行/报错日志") {
            var appLog by remember { mutableStateOf(Engine.appLogText()) }
            LaunchedEffect(Unit) {
                while (true) {
                    appLog = Engine.appLogText()
                    kotlinx.coroutines.delay(1500)
                }
            }
            Text(
                appLog.takeLast(120).ifBlank { "暂无记录" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onStart, shape = RoundedCornerShape(12.dp)) { Text("启动服务") }
            OutlinedButton(onClick = onStop, shape = RoundedCornerShape(12.dp)) { Text("停止") }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun UpdateCard() {
    var text by remember { mutableStateOf("当前版本 ${Engine.VERSION}") }
    var info by remember { mutableStateOf<Engine.UpdateInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    CardBox("版本与更新") {
        Text(text, style = MaterialTheme.typography.bodySmall, color = Dim)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    busy = true
                    text = "检查中…"
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Engine.checkUpdate() }
                        busy = false
                        r.onSuccess { u ->
                            if (Engine.newer(u.version, Engine.VERSION)) {
                                info = u
                                text = "发现新版本 ${u.tag}（当前 ${Engine.VERSION}）"
                            } else {
                                info = null
                                text = "已是最新 ${Engine.VERSION}"
                            }
                        }.onFailure { text = "检查失败：${it.message}" }
                    }
                },
                enabled = !busy,
                shape = RoundedCornerShape(10.dp),
            ) { Text("检查更新") }
            val u = info
            if (u != null) {
                Button(
                    onClick = {
                        busy = true
                        text = "开始下载…"
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching { Engine.downloadUpdate(u) { msg -> ui { text = msg } } }
                            }
                            busy = false
                            r.onSuccess { f ->
                                text = "已下载 ${f.name}，正在打开安装包…"
                                runCatching { Engine.openFile(f) }
                                    .onFailure { text = "打开失败：${it.message}" }
                            }.onFailure { text = "下载失败：${it.message}" }
                        }
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("下载并安装") }
            }
            TextButton(onClick = { Engine.openUrl(u?.page ?: Engine.RELEASES) }) { Text("发布页") }
        }
    }
}

@Composable
private fun ColumnScope.ModelsPane(
    models: List<File>,
    active: File?,
    whisper: List<File>,
    dlText: String?,
    onUse: (File) -> Unit,
    onDelete: (File) -> Unit,
    onDownload: (String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    PaneHeader("模型", "下载或导入 gguf；语音转写用 whisper 小模型", trailing = { Pill("${models.size} 个") })
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        CardBox("当前模型") {
            Text(active?.name ?: "未选择", color = if (active == null) Dim else Mint, style = MaterialTheme.typography.bodyMedium)
            Text(
                "模型目录：${Engine.modelsDir.absolutePath}",
                style = MaterialTheme.typography.bodySmall,
                color = Dim,
            )
        }
        Spacer(Modifier.height(12.dp))
        CardBox("下载") {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("https://…/model.gguf 或 ggml-base.bin") },
                shape = RoundedCornerShape(12.dp),
                maxLines = 2,
            )
            Row(Modifier.padding(top = 10.dp)) {
                Button(onClick = { onDownload(url) }, enabled = url.isNotBlank(), shape = RoundedCornerShape(10.dp)) {
                    Text("开始下载")
                }
            }
            dlText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Mint, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("已下载（${models.size}）") {
            if (models.isEmpty()) {
                Text("还没有模型，用上面的地址下载一个，或把 gguf 放进模型目录", style = MaterialTheme.typography.bodySmall, color = Dim)
            }
            models.forEach { f ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${f.length() / 1048576} MB" + if (f == active) " · 使用中" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (f == active) Mint else Dim,
                        )
                    }
                    TextButton(onClick = { onUse(f) }) { Text("使用") }
                    TextButton(onClick = { onDelete(f) }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (whisper.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            CardBox("语音转写模型") {
                whisper.forEach { Text("${it.name} · ${it.length() / 1048576} MB", style = MaterialTheme.typography.bodySmall) }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

private fun generateKey(): String {
    val bytes = ByteArray(24)
    java.security.SecureRandom().nextBytes(bytes)
    return "sk-" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
