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
import androidx.compose.ui.draw.clip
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
    var portText by remember { mutableStateOf("8081") }
    var gpu by remember { mutableStateOf(false) }
    var gpuOk by remember { mutableStateOf(false) }
    var addModel by remember { mutableStateOf<File?>(null) }
    var gatewayOn by remember { mutableStateOf(DesktopGateway.enabled) }
    var gatewayPortText by remember { mutableStateOf(DesktopGateway.port.toString()) }
    var chatModel by remember { mutableStateOf("") }
    var windowVisible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        ChatParams.load()
        WebSearch.enabled = ChatParams.webSearch
        TrainParams.load()
    }
    LaunchedEffect(Unit) {
        val ok = withContext(Dispatchers.IO) { Engine.gpuAvailable() }
        gpuOk = ok
        if (ok) gpu = true
    }

    /** 托盘：关窗不退出，实例继续在后台跑；托盘菜单可重新显示或退出 */
    LaunchedEffect(Unit) {
        if (java.awt.SystemTray.isSupported()) {
            runCatching {
                val tray = java.awt.SystemTray.getSystemTray()
                val img = java.awt.image.BufferedImage(18, 18, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val g = img.createGraphics()
                g.setRenderingHint(
                    java.awt.RenderingHints.KEY_ANTIALIASING,
                    java.awt.RenderingHints.VALUE_ANTIALIAS_ON,
                )
                g.color = java.awt.Color(0x5CC8FF)
                g.fillRoundRect(0, 0, 18, 18, 7, 7)
                g.dispose()
                val icon = java.awt.TrayIcon(img, "LocalLM ${Engine.VERSION}")
                icon.isImageAutoSize = true
                val menu = java.awt.PopupMenu()
                val show = java.awt.MenuItem("显示主界面")
                show.addActionListener { ui { windowVisible = true } }
                val quit = java.awt.MenuItem("退出 LocalLM")
                quit.addActionListener {
                    MultiServer.shutdown()
                    exitApplication()
                }
                menu.add(show)
                menu.addSeparator()
                menu.add(quit)
                icon.popupMenu = menu
                icon.addActionListener { ui { windowVisible = true } }
                tray.add(icon)
            }.onFailure { Engine.appLog("E", "托盘初始化失败：${it.message}") }
        }
    }

    var dlText by remember { mutableStateOf<String?>(null) }
    var urls by remember { mutableStateOf("") }
    var trainLog by remember { mutableStateOf("") }
    var training by remember { mutableStateOf(false) }
    var trainBase by remember { mutableStateOf<File?>(null) }
    var trainFiles by remember { mutableStateOf(listOf<File>()) }
    var trainProgress by remember { mutableStateOf(TrainProgress()) }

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
        val running = MultiServer.running()
        if (running.isEmpty()) {
            addMsg(Msg(nextId(), "assistant", "还没有运行中的实例，请先到「服务」页添加并启动模型"))
            return
        }
        // 只认「聚合接口（local）」和运行中的基座模型别名；空/失效一律回落到聚合入口
        val useModel = chatModel.takeIf { name ->
            name.isNotBlank() && name != "local" && running.any { it.alias == name }
        } ?: "local"
        addMsg(Msg(nextId(), "user", text))
        addMsg(Msg(nextId(), "assistant", streaming = true))
        input = ""
        busy = true
        val history = msgs.dropLast(2).filter { !it.streaming }.takeLast(10)
            .map { Turn(it.role, it.content) }

        scope.launch(Dispatchers.IO) {
            val tb = StringBuilder()
            val rb = StringBuilder()
            var turns = listOf(Turn("system", SYSTEM_PROMPT)) + history + Turn("user", text)
            // 网关在跑就交给网关搜（web_search 参数），直连实例时才在本地注入
            if (ChatParams.webSearch && !DesktopGateway.running) {
                val ctx = WebSearch.context(text, ChatParams.searchResults)
                if (ctx.isNotBlank()) turns = listOf(Turn("system", ctx)) + turns
            }
            Engine.apiKey = MultiServer.apiKey
            val endpoint = if (DesktopGateway.running) DesktopGateway.baseUrl
            else "http://127.0.0.1:${running.first().port}/v1"
            Engine.chat(
                turns,
                model = useModel,
                url = endpoint,
                temperature = ChatParams.temperature,
                maxTokens = ChatParams.maxTokens,
                topP = ChatParams.topP,
                topK = ChatParams.topK,
                minP = ChatParams.minP,
                repeatPenalty = ChatParams.repeatPenalty,
                seed = ChatParams.seed,
                thinking = ChatParams.thinking,
                webSearch = ChatParams.webSearch,
                searchMode = ChatParams.searchMode,
                searchRounds = ChatParams.searchRounds,
                searchResults = ChatParams.searchResults,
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
        visible = windowVisible,
        onCloseRequest = {
            // 有实例在跑就隐藏到托盘，服务继续在后台运行；没有实例才真正退出
            if (MultiServer.instances.isNotEmpty()) {
                windowVisible = false
            } else {
                MultiServer.shutdown()
                exitApplication()
            }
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
                        listOf("对话", "训练", "服务", "模型", "设置").forEachIndexed { i, label ->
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
                        val live = MultiServer.instances.count { it.phase == "运行中" }
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            Text(
                                when {
                                    live > 0 -> "服务 · $live 个实例在线"
                                    MultiServer.instances.isNotEmpty() -> "实例已全部停止"
                                    else -> "服务未启动"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (live > 0) Mint else Dim,
                            )
                            Text(
                                if (DesktopGateway.running) "聚合 ${DesktopGateway.port}" else "聚合入口未开启",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (DesktopGateway.running) Mint else Dim,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Text(
                                "链路 ${GatewayLog.latest(50).size} 条 · 隧道 " +
                                    (if (Tunnel.cloudflaredOn || Tunnel.easyOn) "开启" else "关闭"),
                                style = MaterialTheme.typography.bodySmall,
                                color = Dim,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }

                    Divider(color = Line)

                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        when (tab) {
                            0 -> ChatPane(
                                msgs = msgs,
                                expanded = expanded,
                                input = input,
                                busy = busy,
                                picked = chatModel,
                                models = listOf("local") + MultiServer.running().map { it.alias },
                                onSelectModel = { chatModel = it },
                                search = ChatParams.webSearch,
                                onSearch = {
                                    ChatParams.webSearch = it
                                    ChatParams.save()
                                    WebSearch.enabled = it
                                },
                                onInput = { input = it },
                                onSend = { send(it) },
                                onOpenSettings = { tab = 4 },
                                onClear = {
                                    msgs.clear()
                                    expanded.clear()
                                },
                                onStop = { /* 单次请求阻塞，暂无中断 */ },
                            )

                            1 -> TrainPane(
                                urls = urls,
                                onUrls = { urls = it },
                                files = trainFiles,
                                onFiles = { trainFiles = it },
                                log = trainLog,
                                busy = training,
                                progress = trainProgress,
                                baseName = (trainBase ?: active)?.name ?: "未选择基座",
                                bases = models,
                                onPickBase = { trainBase = it },
                                onStart = {
                                    val base = trainBase ?: active
                                    val files = trainFiles
                                    val links = Corpus.parseUrls(urls)
                                    when {
                                        base == null -> trainLog = "请先在「模型」页下载，并选中一个基座模型"
                                        files.isEmpty() && links.isEmpty() ->
                                            trainLog = "请添加本地语料文件，或填入至少一个链接"
                                        Trainer.trainer() == null ->
                                            trainLog = "找不到训练器 llama-finetune · ${Trainer.trainerHint}"
                                        else -> {
                                            training = true
                                            trainProgress = TrainProgress()
                                            trainLog = "准备中…"
                                            scope.launch(Dispatchers.IO) {
                                                val started = System.currentTimeMillis()
                                                fun say(line: String) =
                                                    ui { trainLog = (trainLog + "\n" + line).takeLast(8000) }
                                                runCatching {
                                                    say("基座：${base.name}（${Engine.sizeLabel(base.length())}）")
                                                    // 1. 训练必须是 F32 权重，不是就先转
                                                    val trainable = if (Trainer.isF32(base)) {
                                                        say("基座已是 F32，直接训练")
                                                        base
                                                    } else {
                                                        val f32 = File(
                                                            Engine.root,
                                                            "cache/${base.nameWithoutExtension}-f32.gguf",
                                                        )
                                                        if (f32.exists() && f32.length() > base.length() / 2) {
                                                            say("复用已转换的 F32 权重：${f32.name}")
                                                            f32
                                                        } else {
                                                            f32.delete()
                                                            say("基座不是 F32，先转成可训练权重…")
                                                            if (!Trainer.toF32(base, f32) { say(it) }) {
                                                                error("F32 转换失败：指定 llama-quantize，或换一个 F32 基座")
                                                            }
                                                            f32
                                                        }
                                                    }
                                                    // 2. 收集语料
                                                    val sources = ArrayList<Corpus.Source>()
                                                    sources.addAll(Corpus.readFiles(files) { say(it) })
                                                    if (links.isNotEmpty()) sources.addAll(Corpus.crawl(links) { say(it) })
                                                    if (sources.isEmpty()) error("没有可用的语料来源")
                                                    val corpus = Corpus.build(
                                                        sources,
                                                        TrainParams.chunkChars,
                                                        TrainParams.chunksPerPage,
                                                    )
                                                    say("语料 ${corpus.chars} 字符 / ${corpus.chunks} 段 → ${corpus.file.name}")
                                                    say("参数：${TrainParams.summary()}")
                                                    // 3. 训练
                                                    val out = File(
                                                        Engine.modelsDir,
                                                        "trained-${System.currentTimeMillis()}.gguf",
                                                    )
                                                    val code = Trainer.run(
                                                        trainable,
                                                        corpus.file,
                                                        out,
                                                        onLog = { say(it) },
                                                        onProgress = { pr -> ui { trainProgress = pr } },
                                                    )
                                                    if (Trainer.cancelled) {
                                                        ui { trainLog += "\n已停止（原基座未改动）" }
                                                    } else {
                                                        if (code != 0) {
                                                            error("训练进程退出码 $code（日志：${Trainer.lastLog}）")
                                                        }
                                                        if (!out.exists() || out.length() == 0L) {
                                                            error("没有生成模型文件")
                                                        }
                                                        val secs = (System.currentTimeMillis() - started) / 1000
                                                        ui {
                                                            trainProgress = trainProgress.copy(
                                                                epoch = TrainParams.epochs,
                                                                frac = 1f,
                                                                percent = 100f,
                                                            )
                                                            trainLog += "\n训练完成：${out.name}" +
                                                                "（${Engine.sizeLabel(out.length())}，用时 ${secs}s）\n" +
                                                                "已加入模型列表，到「服务」页添加并启动即可"
                                                        }
                                                    }
                                                }.onFailure { e -> ui { trainLog += "\n失败：${e.message}" } }
                                                ui {
                                                    training = false
                                                    refreshModels()
                                                }
                                            }
                                        }
                                    }
                                },
                                onCancel = { Trainer.stop() },
                            )

                            2 -> ServePane(
                                models = models,
                                configs = MultiServer.instances.toList(),
                                gatewayRunning = DesktopGateway.running,
                                gatewayPort = DesktopGateway.port,
                                gatewayError = DesktopGateway.error,
                                gatewayOn = gatewayOn,
                                onGatewayOn = {
                                    gatewayOn = it
                                    DesktopGateway.enabled = it
                                    if (it) DesktopGateway.restart() else DesktopGateway.stop()
                                },
                                gatewayPortText = gatewayPortText,
                                onGatewayPortText = { gatewayPortText = it },
                                onGatewayPort = {
                                    val p = gatewayPortText.toIntOrNull()
                                    if (p == null || p !in 1024..65535) {
                                        serverLog.add("网关端口范围 1024-65535")
                                    } else {
                                        DesktopGateway.port = p
                                        DesktopGateway.restart()
                                    }
                                },
                                lan = lan,
                                onLan = {
                                    lan = it
                                    MultiServer.lan = it
                                    // 对外开放自动补一个 Key，避免裸奔
                                    if (it && apiKey.isBlank()) apiKey = generateKey()
                                    if (it) MultiServer.apiKey = apiKey
                                    DesktopGateway.restart()
                                },
                                apiKey = apiKey,
                                onApiKey = {
                                    apiKey = it
                                    MultiServer.apiKey = it
                                },
                                onGenerate = {
                                    apiKey = generateKey()
                                    MultiServer.apiKey = apiKey
                                },
                                addModel = addModel ?: models.firstOrNull(),
                                onAddModel = { addModel = it },
                                addPort = portText,
                                onAddPort = { portText = it },
                                gpu = gpu,
                                onGpu = { gpu = it },
                                gpuOk = gpuOk,
                                onAdd = {
                                    val m = addModel ?: models.firstOrNull()
                                    if (m == null) {
                                        serverLog.add("请先到「模型」页下载或导入 gguf")
                                    } else {
                                        MultiServer.lan = lan
                                        MultiServer.apiKey = apiKey
                                        val p = portText.toIntOrNull()?.takeIf { it in 1024..65535 }
                                        MultiServer.add(m, gpu, p, DesktopGateway.port)
                                        portText = ""
                                        DesktopGateway.restart()
                                    }
                                },
                                onStop = { inst ->
                                    MultiServer.stop(inst)
                                    DesktopGateway.sync()
                                },
                                onRemove = { inst ->
                                    MultiServer.remove(inst)
                                    DesktopGateway.sync()
                                },
                                onStopAll = {
                                    MultiServer.stopAll()
                                    DesktopGateway.stop()
                                },
                                onStartAll = {
                                    MultiServer.startAll()
                                    DesktopGateway.restart()
                                },
                                gatewayLogs = GatewayLog.latest(50),
                                onClearLogs = { GatewayLog.clear() },
                                appLog = serverLog,
                            )

                            3 -> ModelsPane(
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

                            else -> ChatSettingsPane()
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
    picked: String,
    models: List<String>,
    onSelectModel: (String) -> Unit,
    search: Boolean,
    onSearch: (Boolean) -> Unit,
    onInput: (String) -> Unit,
    onSend: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onClear: () -> Unit,
    onStop: () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(msgs.size, msgs.lastOrNull()?.content) {
        if (msgs.isNotEmpty()) listState.scrollToItem(msgs.lastIndex)
    }
    val current = picked.ifBlank { "local" }
    val label = if (current == "local") "聚合接口（自动路由）" else current
    PaneHeader(
        "对话",
        "模型 · $label · ${ChatParams.summary()}",
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(if (busy) "生成中" else "就绪")
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = onClear,
                    enabled = msgs.isNotEmpty() && !busy,
                ) { Text("清空", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(30.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) { Text("参数", fontSize = 11.sp) }
            }
        },
    )
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(msgs) { m -> Bubble(m, expanded[m.id] == true) { expanded[m.id] = !(expanded[m.id] ?: false) } }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("模型", style = MaterialTheme.typography.labelSmall, color = Dim)
        // 只有「聚合接口」和运行中的基座对话模型可选；mmproj / whisper 从不进这个列表
        models.forEach { name ->
            val pickedThis = name == current
            Surface(
                color = if (pickedThis) MintSoft else Card,
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, if (pickedThis) Mint else Line),
                modifier = Modifier.clickable { onSelectModel(name) },
            ) {
                Text(
                    if (name == "local") "聚合接口" else name,
                    fontSize = 11.sp,
                    color = if (pickedThis) Mint else Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text("思考时联网", style = MaterialTheme.typography.labelSmall, color = if (search) Mint else Dim)
        Switch(checked = search, onCheckedChange = onSearch, modifier = Modifier.height(28.dp))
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
private fun ParamField(
    label: String,
    hint: String,
    value: String,
    resetToken: Int,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onValue: (String) -> Unit,
) {
    var text by remember(resetToken) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onValue(it)
        },
        modifier = modifier.padding(top = 8.dp),
        label = { Text("$label · $hint", style = MaterialTheme.typography.bodySmall) },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        shape = RoundedCornerShape(12.dp),
        maxLines = 1,
    )
}

/** 对话参数设置页：改了就落盘，下一次对话请求立即生效 */
@Composable
private fun ColumnScope.ChatSettingsPane() {
    var resetToken by remember { mutableStateOf(0) }
    PaneHeader("对话参数", "调节聚合接口模型的采样、思考与联网补充", trailing = { Pill("自动保存") })
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
    ) {
        CardBox("采样") {
            ParamField("temperature", "0~2，越大越发散", ChatParams.temperature.toString(), resetToken) { v ->
                v.toDoubleOrNull()?.takeIf { it in 0.0..2.0 }?.let {
                    ChatParams.temperature = it; ChatParams.save()
                }
            }
            ParamField("max_tokens", "单次最多生成多少 token", ChatParams.maxTokens.toString(), resetToken) { v ->
                v.toIntOrNull()?.takeIf { it in 64..32768 }?.let {
                    ChatParams.maxTokens = it; ChatParams.save()
                }
            }
            ParamField("top_p", "0~1，核采样累积概率", ChatParams.topP.toString(), resetToken) { v ->
                v.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let {
                    ChatParams.topP = it; ChatParams.save()
                }
            }
            ParamField("top_k", "0 表示关闭", ChatParams.topK.toString(), resetToken) { v ->
                v.toIntOrNull()?.takeIf { it in 0..200 }?.let {
                    ChatParams.topK = it; ChatParams.save()
                }
            }
            ParamField("min_p", "0~1，低于该概率的候选直接丢弃", ChatParams.minP.toString(), resetToken) { v ->
                v.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let {
                    ChatParams.minP = it; ChatParams.save()
                }
            }
            ParamField("repeat_penalty", "0.5~2，越大越不重复", ChatParams.repeatPenalty.toString(), resetToken) { v ->
                v.toDoubleOrNull()?.takeIf { it in 0.5..2.0 }?.let {
                    ChatParams.repeatPenalty = it; ChatParams.save()
                }
            }
            ParamField("seed", "-1 表示每次随机", ChatParams.seed.toString(), resetToken) { v ->
                v.toIntOrNull()?.let { ChatParams.seed = it; ChatParams.save() }
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("思考与联网") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("思考链路", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "打开后模型先输出思考过程（可折叠展开），再给答案；关闭则直接作答。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Dim,
                    )
                }
                Switch(
                    checked = ChatParams.thinking,
                    onCheckedChange = {
                        ChatParams.thinking = it
                        ChatParams.save()
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("思考时搜索网络资料补充", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "请求带 web_search=true，网关先补资料再让模型作答。" +
                            "「先搜一次」用问句搜一轮；「边想边搜」让模型自己出检索词，最多搜几轮。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Dim,
                    )
                }
                Switch(
                    checked = ChatParams.webSearch,
                    onCheckedChange = {
                        ChatParams.webSearch = it
                        ChatParams.save()
                        WebSearch.enabled = it
                    },
                )
            }
            if (ChatParams.webSearch) {
                Row(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("pre" to "先搜一次", "think" to "边想边搜").forEach { (value, label) ->
                        val on = ChatParams.searchMode == value
                        Surface(
                            color = if (on) MintSoft else Card,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (on) Mint else Line),
                            modifier = Modifier.clickable {
                                ChatParams.searchMode = value
                                ChatParams.save()
                            },
                        ) {
                            Text(
                                label,
                                fontSize = 11.sp,
                                color = if (on) Mint else Dim,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ParamField(
                        "web_search_rounds",
                        "边想边搜最多几轮（1~5）",
                        ChatParams.searchRounds.toString(),
                        resetToken,
                        Modifier.weight(1f),
                    ) { v ->
                        v.toIntOrNull()?.takeIf { it in 1..5 }?.let {
                            ChatParams.searchRounds = it; ChatParams.save()
                        }
                    }
                    ParamField(
                        "web_search_results",
                        "每次取几条资料（1~8）",
                        ChatParams.searchResults.toString(),
                        resetToken,
                        Modifier.weight(1f),
                    ) { v ->
                        v.toIntOrNull()?.takeIf { it in 1..8 }?.let {
                            ChatParams.searchResults = it; ChatParams.save()
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("思考预算（上下文长度）", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "实例启动时的 --ctx-size：${MultiServer.ctx}，改它要重启实例",
                        style = MaterialTheme.typography.bodySmall,
                        color = Dim,
                    )
                }
                Text("${MultiServer.ctx}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Mint)
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("说明") {
            Text(
                "参数会写进 chat-params.json，重启后仍然生效；外部客户端走聚合接口时也能自己带这些字段，" +
                    "网关只补缺失的思考开关，不会覆盖调用方显式传入的值。",
                style = MaterialTheme.typography.bodySmall,
                color = Dim,
            )
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        ChatParams.reset()
                        WebSearch.enabled = ChatParams.webSearch
                        resetToken++
                    },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("恢复默认") }
                OutlinedButton(
                    onClick = {
                        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
                            java.awt.datatransfer.StringSelection(ChatParams.summary()),
                            null,
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("复制参数摘要") }
            }
        }
        Spacer(Modifier.height(20.dp))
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
    files: List<File>,
    onFiles: (List<File>) -> Unit,
    log: String,
    busy: Boolean,
    progress: TrainProgress,
    baseName: String,
    bases: List<File>,
    onPickBase: (File) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
) {
    var showBases by remember { mutableStateOf(false) }
    val trainer = Trainer.trainer()
    val base = bases.firstOrNull { it.name == baseName }
    PaneHeader(
        "训练",
        "本地语料 + 链接，在本机用 llama-finetune 全参微调",
        trailing = { Pill(if (busy) "训练中" else "空闲", if (busy) Color(0xFFB26B00) else Mint) },
    )
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        // ---- 进度 ----
        CardBox("进度") {
            TrainProgressBar(progress.percent / 100f)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        busy -> "第 ${progress.epoch + 1}/${TrainParams.epochs} 轮 · " +
                            "${progress.percent.toInt()}%"
                        progress.percent >= 100f -> "训练完成"
                        else -> "等待开始"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (busy) Mint else Dim,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    progress.loss?.let { "loss ${"%.3f".format(it)}" } ?: "loss —",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Dim,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        // ---- 语料 ----
        CardBox("训练语料") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (files.isEmpty()) "还没有本地文件" else "本地文件 ${files.size} 个",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (files.isEmpty()) Dim else Mint,
                )
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = {
                        val picked = chooseCorpusFiles()
                        if (picked.isNotEmpty()) onFiles((files + picked).distinctBy { it.absolutePath })
                    },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(30.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) { Text("添加文件", fontSize = 11.sp) }
                if (files.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { onFiles(emptyList()) }) { Text("清空", fontSize = 11.sp) }
                }
            }
            if (files.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    files.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                f.name,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(Engine.sizeLabel(f.length()), fontSize = 10.sp, color = Dim)
                            TextButton(onClick = { onFiles(files - f) }) { Text("移除", fontSize = 11.sp) }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = urls,
                onValueChange = onUrls,
                modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(top = 6.dp),
                placeholder = { Text("也可以贴链接，每行一个\nhttps://example.com/doc1") },
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(12.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        // ---- 基座 ----
        CardBox("基座模型") {
            Box {
                OutlinedButton(onClick = { showBases = true }, shape = RoundedCornerShape(10.dp)) {
                    Text(baseName, color = Mint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = showBases, onDismissRequest = { showBases = false }) {
                    if (bases.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("还没有模型，先去「模型」页下载") },
                            onClick = { showBases = false },
                        )
                    }
                    bases.forEach { f ->
                        val tag = buildList {
                            Engine.quantOf(f.name).takeIf { it.isNotBlank() }?.let { add(it) }
                            add(if (Engine.trainableOf(f.name)) "可训练" else "需转 F32")
                        }.joinToString(" · ")
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "${f.name}（$tag）",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = { onPickBase(f); showBases = false },
                        )
                    }
                }
            }
            val f32 = base != null && Trainer.isF32(base)
            Text(
                when {
                    base == null -> "选一个基座：训练会读它并产出新模型，原文件不改动"
                    f32 -> "基座是 F32，可直接训练"
                    else -> "基座是量化权重：开始时会先用 llama-quantize 转一份 F32 到 cache/"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (base == null) Dim else if (f32) Mint else Color(0xFFB26B00),
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                if (trainer != null) "训练器：${trainer.absolutePath}" else "训练器未找到 · ${Trainer.trainerHint}",
                style = MaterialTheme.typography.bodySmall,
                color = if (trainer != null) Dim else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        // ---- 参数 ----
        CardBox("训练参数") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ParamField("epochs", "1~20", TrainParams.epochs.toString(), 0, Modifier.weight(1f)) { v ->
                    v.toIntOrNull()?.takeIf { it in 1..20 }?.let {
                        TrainParams.epochs = it; TrainParams.save()
                    }
                }
                ParamField("ctx / batch", "128~4096", TrainParams.ctxSize.toString(), 0, Modifier.weight(1f)) { v ->
                    v.toIntOrNull()?.takeIf { it in 128..4096 }?.let {
                        TrainParams.ctxSize = it; TrainParams.save()
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ParamField("learning_rate", "如 1e-4", TrainParams.learningRate, 0, Modifier.weight(1f)) { v ->
                    if (v.isBlank() || v.toDoubleOrNull() != null || v.matches(Regex("[0-9.eE+-]+"))) {
                        TrainParams.learningRate = v; TrainParams.save()
                    }
                }
                ParamField("seed", "-1 随机", TrainParams.seed.toString(), 0, Modifier.weight(1f)) { v ->
                    v.toIntOrNull()?.let { TrainParams.seed = it; TrainParams.save() }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ParamField("threads", "0 = 自动", TrainParams.threads.toString(), 0, Modifier.weight(1f)) { v ->
                    v.toIntOrNull()?.takeIf { it in 0..256 }?.let {
                        TrainParams.threads = it; TrainParams.save()
                    }
                }
                ParamField("分块字符", "200~2000", TrainParams.chunkChars.toString(), 0, Modifier.weight(1f)) { v ->
                    v.toIntOrNull()?.takeIf { it in 200..2000 }?.let {
                        TrainParams.chunkChars = it; TrainParams.save()
                    }
                }
                ParamField("每源段数", "1~200", TrainParams.chunksPerPage.toString(), 0, Modifier.weight(1f)) { v ->
                    v.toIntOrNull()?.takeIf { it in 1..200 }?.let {
                        TrainParams.chunksPerPage = it; TrainParams.save()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("优化器", style = MaterialTheme.typography.labelSmall, color = Dim)
                listOf("sgd", "adamw").forEach { name ->
                    val picked = TrainParams.optimizer == name
                    Surface(
                        color = if (picked) MintSoft else Card,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (picked) Mint else Line),
                        modifier = Modifier.padding(start = 6.dp).clickable {
                            TrainParams.optimizer = name
                            TrainParams.save()
                        },
                    ) {
                        Text(
                            name,
                            fontSize = 11.sp,
                            color = if (picked) Mint else Dim,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { TrainParams.reset() }) { Text("恢复默认", fontSize = 11.sp) }
            }
            Text(
                "命令行：llama-finetune -m <基座> -f <语料> -o <输出> -c ${TrainParams.ctxSize} " +
                    "-b ${TrainParams.ctxSize} -t ${TrainParams.threadCount()} --epochs ${TrainParams.epochs} " +
                    "-opt ${TrainParams.optimizer} -lr ${TrainParams.learningRate} --seed ${TrainParams.seed}",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = Dim,
                modifier = Modifier.padding(top = 6.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ParamField("训练器路径", "留空用 bin/ 或 PATH", TrainParams.trainerPath, 0, Modifier.weight(1f)) { v ->
                    TrainParams.trainerPath = v; TrainParams.save()
                }
                ParamField("量化器路径", "转 F32 用", TrainParams.quantizerPath, 0, Modifier.weight(1f)) { v ->
                    TrainParams.quantizerPath = v; TrainParams.save()
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // ---- 日志 ----
        CardBox("日志") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    Trainer.lastLog.takeIf { it.isNotBlank() } ?: "训练器输出会实时显示在这里",
                    style = MaterialTheme.typography.bodySmall,
                    color = Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (log.isNotBlank()) {
                    TextButton(onClick = { copyText(log.takeLast(4000)) }) { Text("复制", fontSize = 11.sp) }
                }
            }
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onStart, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("开始训练") }
            if (busy) {
                OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(12.dp)) { Text("停止") }
            }
            Text(
                if (busy) "杀掉子进程即停止，已产出的部分不会保留" else "训练在原模型之外产出新 gguf，不覆盖原文件",
                style = MaterialTheme.typography.bodySmall,
                color = Dim,
                maxLines = 2,
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun TrainProgressBar(fraction: Float) {
    val safe = fraction.coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(6.dp)
            .background(Line, RoundedCornerShape(3.dp))
            .clip(RoundedCornerShape(3.dp)),
    ) {
        Box(Modifier.fillMaxWidth(safe).fillMaxHeight().background(if (safe >= 1f) Mint else Color(0xFFB26A00)))
    }
}

/** 选本地语料文件：多选、只挑文件 */
private fun chooseCorpusFiles(): List<File> {
    val chooser = javax.swing.JFileChooser().apply {
        dialogTitle = "选择训练语料（txt / md / jsonl 等文本）"
        isMultiSelectionEnabled = true
        fileSelectionMode = javax.swing.JFileChooser.FILES_ONLY
    }
    return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
        chooser.selectedFiles.toList()
    } else {
        emptyList()
    }
}

@Composable
private fun ColumnScope.ServePane(
    models: List<File>,
    configs: List<MultiServer.Instance>,
    gatewayRunning: Boolean,
    gatewayPort: Int,
    gatewayError: String?,
    gatewayOn: Boolean,
    onGatewayOn: (Boolean) -> Unit,
    gatewayPortText: String,
    onGatewayPortText: (String) -> Unit,
    onGatewayPort: () -> Unit,
    lan: Boolean,
    onLan: (Boolean) -> Unit,
    apiKey: String,
    onApiKey: (String) -> Unit,
    onGenerate: () -> Unit,
    addModel: File?,
    onAddModel: (File) -> Unit,
    addPort: String,
    onAddPort: (String) -> Unit,
    gpu: Boolean,
    onGpu: (Boolean) -> Unit,
    gpuOk: Boolean,
    onAdd: () -> Unit,
    onStop: (MultiServer.Instance) -> Unit,
    onRemove: (MultiServer.Instance) -> Unit,
    onStopAll: () -> Unit,
    onStartAll: () -> Unit,
    gatewayLogs: List<GatewayEntry>,
    onClearLogs: () -> Unit,
    appLog: List<String>,
) {
    var showModels by remember { mutableStateOf(false) }
    val live = configs.count { it.phase == "运行中" }
    PaneHeader(
        "本地服务",
        "多实例 + 统一入口，OpenAI 兼容接口",
        trailing = { Pill(if (live > 0) "运行中 $live" else "已停止", if (live > 0) Mint else Dim) },
    )
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        CardBox("服务实例") {
            if (configs.isEmpty()) {
                Text("还没有实例，先在下面添加一个模型", style = MaterialTheme.typography.bodySmall, color = Dim)
            }
            configs.forEach { inst ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${inst.alias} · ${inst.port}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            "${inst.phase} · ${if (inst.gpu) "GPU" else "CPU"} · 线程按实例均分",
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                inst.phase == "运行中" -> Mint
                                inst.phase.contains("异常") || inst.phase.contains("超时") ->
                                    MaterialTheme.colorScheme.error
                                else -> Dim
                            },
                        )
                    }
                    if (inst.phase != "已停止") {
                        OutlinedButton(onClick = { onStop(inst) }, shape = RoundedCornerShape(8.dp)) { Text("停止") }
                        Spacer(Modifier.width(6.dp))
                    }
                    OutlinedButton(onClick = { onRemove(inst) }, shape = RoundedCornerShape(8.dp)) { Text("移除") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onStopAll,
                    enabled = live > 0,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("全部停止") }
                OutlinedButton(
                    onClick = onStartAll,
                    enabled = configs.isNotEmpty() && live < configs.size,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("全部启动") }
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("新增实例") {
            Box {
                OutlinedButton(onClick = { showModels = true }, shape = RoundedCornerShape(10.dp)) {
                    Text(addModel?.name ?: "选择模型", color = Mint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = showModels, onDismissRequest = { showModels = false }) {
                    models.forEach { f ->
                        DropdownMenuItem(text = { Text(f.name) }, onClick = { onAddModel(f); showModels = false })
                    }
                }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = addPort,
                    onValueChange = { onAddPort(it.filter { c -> c.isDigit() }.take(5)) },
                    modifier = Modifier.weight(1f),
                    label = { Text("端口（空=自动，默认 8081）") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GPU 加速（Vulkan，-ngl 99）", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (gpuOk) "已检测到 Vulkan 设备，默认开启；失败自动回退 CPU"
                        else "当前 llama-server 没有 GPU 后端（仅 CPU）",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (gpuOk) Mint else Dim,
                    )
                }
                Switch(checked = gpu, onCheckedChange = onGpu, enabled = gpuOk)
            }
            Button(onClick = onAdd, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 10.dp)) {
                Text("添加并启动")
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("统一入口 · 多模型聚合") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("一个端口拿到全部模型", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        when {
                            gatewayRunning -> "已运行 ${DesktopGateway.baseUrl}"
                            gatewayError != null -> "启动失败：$gatewayError"
                            gatewayOn -> "有实例运行时会自动开启"
                            else -> "关闭后只能逐个实例端口访问"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            gatewayError != null -> MaterialTheme.colorScheme.error
                            gatewayRunning -> Mint
                            else -> Dim
                        },
                    )
                }
                Switch(checked = gatewayOn, onCheckedChange = onGatewayOn)
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = gatewayPortText,
                    onValueChange = { onGatewayPortText(it.filter { c -> c.isDigit() }.take(5)) },
                    modifier = Modifier.weight(1f),
                    label = { Text("网关端口") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onGatewayPort, shape = RoundedCornerShape(10.dp)) { Text("应用") }
            }
            if (gatewayRunning) {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            java.awt.Toolkit.getDefaultToolkit().systemClipboard
                                .setContents(java.awt.datatransfer.StringSelection(DesktopGateway.baseUrl), null)
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("复制 Base URL") }
                    Text(
                        "${configs.count { it.phase == "运行中" }} 个模型：${configs.filter { it.phase == "运行中" }.joinToString("、") { it.alias }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Dim,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        PublicAccessCard()
        Spacer(Modifier.height(12.dp))
        CardBox("链路日志") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (gatewayLogs.isEmpty()) {
                        "还没有请求。客户端连上 ${DesktopGateway.baseUrl} 后会在这里逐条记录。"
                    } else {
                        "最近 ${gatewayLogs.size} 条 · 来源 / 模型 / 状态 / 耗时"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Dim,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = onClearLogs,
                    enabled = gatewayLogs.isNotEmpty(),
                    shape = RoundedCornerShape(8.dp),
                ) { Text("清空") }
            }
            if (gatewayLogs.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    gatewayLogs.asReversed().forEach { e -> GatewayLogRow(e) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        CardBox("访问控制") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("允许局域网访问", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (lan) "网关与实例都绑 0.0.0.0，同网段可访问（改完自动重启）"
                        else "仅本机 127.0.0.1 可访问",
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
                label = { Text("API Key（留空则不鉴权，开启局域网自动生成）") },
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
            if (lan) {
                val ip = Engine.lanIp()
                Text(
                    "局域网：http://${ip ?: "无可用网卡"}:$gatewayPort/v1",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Mint,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(
                "公开接口为明文 HTTP，务必保留 API Key；公网调试请用端口转发或 cloudflared / frp / ssh -R。" +
                    "改动端口或局域网开关后实例会自动重启以生效。",
                style = MaterialTheme.typography.bodySmall,
                color = Dim,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        CardBox("实例日志") {
            val log = configs.lastOrNull()?.log?.takeLast(60)?.joinToString("\n").orEmpty()
            Text(
                log.ifBlank { "暂无输出" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(12.dp))
        UpdateCard()
        Spacer(Modifier.height(12.dp))
        CardBox("运行/报错日志") {
            var fileLog by remember { mutableStateOf(Engine.appLogText()) }
            LaunchedEffect(Unit) {
                while (true) {
                    fileLog = Engine.appLogText()
                    kotlinx.coroutines.delay(1500)
                }
            }
            Text(
                (appLog.takeLast(20).joinToString("\n") + "\n" + fileLog).trim().ifBlank { "暂无记录" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun GatewayLogRow(e: GatewayEntry) {
    val ok = e.status in 200..299
    val t = remember(e.time) {
        java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(java.time.ZoneId.systemDefault())
            .format(java.time.Instant.ofEpochMilli(e.time))
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(t, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Dim)
        Spacer(Modifier.width(8.dp))
        Text(
            e.source,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = Dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(108.dp),
        )
        Text(
            "${e.method} ${e.path}" + if (e.model.isNotBlank()) " · ${e.model}" else "",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${e.status} · ${e.ms}ms",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = if (ok) Mint else MaterialTheme.colorScheme.error,
        )
    }
}

private fun copyText(text: String) {
    runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard
            .setContents(java.awt.datatransfer.StringSelection(text), null)
    }
}

/** 公网访问：cloudflared 临时隧道 + EasyTier 虚拟内网，两个都是可选开关 */
@Composable
private fun PublicAccessCard() {
    val cfBin = Tunnel.cloudflaredBin()
    val etBin = Tunnel.easytierBin()
    CardBox("公网访问 · 可选") {
        Text(
            "都不需要改路由：cloudflared 给一个临时 https 域名（免登录），" +
                "EasyTier 把设备拉进虚拟内网用虚拟 IP 直连。开启前先让上面的聚合接口跑起来。",
            style = MaterialTheme.typography.bodySmall,
            color = Dim,
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("cloudflared 隧道", style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        cfBin == null -> "未安装 · ${Tunnel.cloudflaredHint}"
                        !DesktopGateway.running && !Tunnel.cloudflaredOn -> "聚合接口未运行，先打开上面的统一入口"
                        else -> Tunnel.cloudflaredState
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        Tunnel.cloudflaredUrl.isNotBlank() -> Mint
                        cfBin == null -> MaterialTheme.colorScheme.error
                        else -> Dim
                    },
                )
            }
            Switch(
                checked = Tunnel.cloudflaredOn,
                onCheckedChange = { on ->
                    if (on) Tunnel.startCloudflared(DesktopGateway.port) else Tunnel.stopCloudflared()
                },
                enabled = cfBin != null && (DesktopGateway.running || Tunnel.cloudflaredOn),
            )
        }
        if (Tunnel.cloudflaredUrl.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${Tunnel.cloudflaredUrl}/v1",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Mint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { copyText("${Tunnel.cloudflaredUrl}/v1") },
                    shape = RoundedCornerShape(8.dp),
                ) { Text("复制") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("EasyTier 组网", style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        etBin == null -> "未安装 · ${Tunnel.easytierHint}"
                        Tunnel.easyIp.isNotBlank() -> "${Tunnel.easyState} · 虚拟 IP ${Tunnel.easyIp}"
                        else -> Tunnel.easyState
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        Tunnel.easyIp.isNotBlank() -> Mint
                        etBin == null -> MaterialTheme.colorScheme.error
                        else -> Dim
                    },
                )
            }
            Switch(
                checked = Tunnel.easyOn,
                onCheckedChange = { on ->
                    if (on) Tunnel.startEasyTier() else Tunnel.stopEasyTier()
                },
                enabled = etBin != null,
            )
        }
        if (etBin != null) {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = Tunnel.easyNetwork,
                    onValueChange = { Tunnel.easyNetwork = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("网络名") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
                OutlinedTextField(
                    value = Tunnel.easySecret,
                    onValueChange = { Tunnel.easySecret = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("网络密码") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 1,
                )
            }
            OutlinedTextField(
                value = Tunnel.easyPeer,
                onValueChange = { Tunnel.easyPeer = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text("对端 Peer（可空，如 tcp://1.2.3.4:11010）") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                maxLines = 1,
            )
            if (Tunnel.easyIp.isNotBlank()) {
                Text(
                    "http://${Tunnel.easyIp}:${DesktopGateway.port}/v1",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Mint,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        if (Tunnel.cloudflaredLog.isNotBlank() || Tunnel.easyLog.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                (Tunnel.cloudflaredLog + Tunnel.easyLog).takeLast(1500),
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(8.dp))
        Column {
            Tunnel.publicUrls(DesktopGateway.port).forEach { (name, url) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.labelSmall, color = Dim, modifier = Modifier.width(78.dp))
                    Text(
                        url,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { copyText(url) }) { Text("复制", fontSize = 11.sp) }
                }
            }
        }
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
                if (u.asset != null) {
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
                } else {
                    OutlinedButton(
                        onClick = { Engine.openUrl(u.page) },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("去下载安装包") }
                }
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
                        val quant = Engine.quantOf(f.name)
                        val params = Engine.paramsOf(f.name)
                        val tags = buildList {
                            add(Engine.sizeLabel(f.length()))
                            if (quant.isNotBlank()) add(quant)
                            if (params.isNotBlank()) add(params)
                            if (MultiServer.hasVision(f)) add("视觉")
                            add(if (Engine.trainableOf(f.name)) "可训练" else "仅推理")
                        }
                        Text(
                            (if (f == active) "使用中 · " else "") + tags.joinToString(" · "),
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
