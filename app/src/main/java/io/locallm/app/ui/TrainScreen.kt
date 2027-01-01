package io.locallm.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.train.TrainManager
import io.locallm.app.train.TrainOptions
import io.locallm.app.train.TrainParams
import kotlin.math.roundToInt

@Composable
fun TrainScreen(vm: AppViewModel) {
    val state by vm.train.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val metas by vm.metas.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val corpus by vm.corpusFiles.collectAsStateWithLifecycle()

    var urls by rememberSaveable { mutableStateOf("") }
    var paste by rememberSaveable { mutableStateOf("") }
    var epochs by rememberSaveable { mutableIntStateOf(TrainParams.epochs()) }
    var ctx by rememberSaveable { mutableIntStateOf(TrainParams.ctxSize()) }
    var lr by rememberSaveable { mutableStateOf(TrainParams.learningRate()) }
    var optimizer by rememberSaveable { mutableStateOf(TrainParams.optimizer()) }
    var seed by rememberSaveable { mutableStateOf(TrainParams.seed().toString()) }
    var threads by rememberSaveable { mutableStateOf(TrainParams.threads().toString()) }
    var chunkChars by rememberSaveable { mutableStateOf(TrainParams.chunkChars().toString()) }
    var perPage by rememberSaveable { mutableStateOf(TrainParams.chunksPerPage().toString()) }
    var basePath by remember { mutableStateOf<String?>(null) }
    var showBases by remember { mutableStateOf(false) }

    val pickCorpus = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.importCorpus(uris)
    }

    // 默认用对话当前模型，但允许单独挑一个更小的基座
    val base = models.firstOrNull { it.file.absolutePath == basePath }?.file ?: active
    val meta = base?.let { metas[it.name] }
    val linkCount = urls.split('\n', ' ', ',').count { it.trim().startsWith("http") }
    val options = TrainOptions(
        epochs = epochs,
        ctxSize = ctx,
        learningRate = lr.trim().ifBlank { "1e-4" },
        optimizer = optimizer,
        seed = seed.toIntOrNull() ?: 42,
        threads = threads.toIntOrNull() ?: 0,
        chunkChars = chunkChars.toIntOrNull() ?: 600,
        chunksPerPage = perPage.toIntOrNull() ?: 20,
    )

    /** 参数改完就落盘，下次进来还是这套 */
    fun persistOptions() {
        TrainParams.setEpochs(epochs)
        TrainParams.setCtxSize(ctx)
        TrainParams.setLearningRate(options.learningRate)
        TrainParams.setOptimizer(optimizer)
        TrainParams.setSeed(options.seed)
        TrainParams.setThreads(options.threads)
        TrainParams.setChunkChars(options.chunkChars)
        TrainParams.setChunksPerPage(options.chunksPerPage)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "训练",
            "本地文件 / 链接 / 粘贴文本，在本机微调当前基座",
            trailing = {
                if (state.busy) Pill("进行中") else Pill("空闲", MaterialTheme.colorScheme.onSurfaceVariant)
            },
        )

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SectionCard(title = "训练数据源", trailing = { Pill("$linkCount 链接 · ${corpus.size} 文件") }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { pickCorpus.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("添加文件", style = MaterialTheme.typography.bodySmall) }
                    if (corpus.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { vm.clearCorpus() },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("清空", style = MaterialTheme.typography.bodySmall) }
                    }
                }
                corpus.takeLast(5).forEach { f ->
                    Text(
                        "· ${f.name}（${f.length() / 1024} KB）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "支持 txt / md / json / csv 等纯文本；导入后整篇都会进语料",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = urls,
                    onValueChange = { urls = it },
                    modifier = Modifier.fillMaxWidth().height(112.dp),
                    placeholder = { Text("每行一个链接，例如：\nhttps://example.com/doc1") },
                    shape = RoundedCornerShape(14.dp),
                )
                OutlinedTextField(
                    value = paste,
                    onValueChange = { paste = it },
                    modifier = Modifier.fillMaxWidth().height(112.dp).padding(top = 8.dp),
                    placeholder = { Text("也可以直接粘贴一段正文（40 字符以上）作为语料") },
                    shape = RoundedCornerShape(14.dp),
                )
            }

            Spacer(Modifier.height(12.dp))

            SectionCard(title = "训练参数") {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { showBases = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "基座：" + (base?.name ?: "未选择"),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(expanded = showBases, onDismissRequest = { showBases = false }) {
                        if (models.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("还没有模型，先去「模型」页下载") },
                                onClick = { showBases = false },
                            )
                        }
                        models.forEach { m ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        (if (base?.name == m.name) "✓ " else "") + m.name,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                },
                                onClick = {
                                    basePath = m.file.absolutePath
                                    showBases = false
                                },
                            )
                        }
                    }
                }
                if (meta != null) {
                    Text(
                        "${meta.architecture} · ${meta.paramLabel} 参数 · ${meta.quantLabel}" +
                            if (meta.isF32) " · 可直接训练" else " · 训练前自动转 F32",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                ParamSlider("训练轮数", "$epochs", epochs.toFloat(), 1f..10f, 8) {
                    epochs = it.roundToInt().coerceIn(1, 10)
                }
                ParamSlider("上下文长度", "$ctx", ctx.toFloat(), 256f..2048f, 6) {
                    ctx = (it / 256).roundToInt().coerceIn(1, 8) * 256
                }
                Spacer(Modifier.height(6.dp))
                ParamField("学习率 lr", "1e-4", lr) { lr = it }
                ParamField("随机种子 seed", "42", seed) { seed = it }
                ParamField("线程 threads", "0 = 自动", threads) { threads = it }
                ParamField("分块字符", "200~2000", chunkChars) { chunkChars = it }
                ParamField("每源段数", "1~200", perPage) { perPage = it }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("sgd", "adamw").forEach { name ->
                        if (optimizer == name) {
                            Button(onClick = { optimizer = name }, shape = RoundedCornerShape(10.dp)) {
                                Text(name, style = MaterialTheme.typography.bodySmall)
                            }
                        } else {
                            OutlinedButton(onClick = { optimizer = name }, shape = RoundedCornerShape(10.dp)) {
                                Text(name, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                Text(
                    options.summary(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            if (state.pages > 0 || state.chars > 0) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("语料来源", "${state.pages}", Modifier.weight(1f))
                    StatTile("语料字符", "${state.chars}", Modifier.weight(1f))
                    StatTile("当前 loss", state.loss?.let { "%.3f".format(it) } ?: "—", Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
                progress = { (state.progress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    state.message.ifBlank { "等待开始" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.stage == TrainManager.Stage.ERROR) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "${state.progress.toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(Modifier.height(14.dp))
            LogBox(state.log, Modifier.height(220.dp))
            Spacer(Modifier.height(16.dp))
        }

        Surface(
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(
                    onClick = {
                        persistOptions()
                        vm.startTraining(urls, options, corpus, paste, base)
                    },
                    enabled = !state.busy && base != null &&
                        (linkCount > 0 || corpus.isNotEmpty() || paste.trim().length >= 40),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(if (state.busy) "训练中…" else "开始训练") }
                OutlinedButton(
                    onClick = { vm.cancelTraining() },
                    enabled = state.busy,
                    modifier = Modifier.padding(start = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("停止") }
            }
        }
    }
}

@Composable
private fun ParamField(label: String, hint: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = MaterialTheme.typography.bodySmall) },
        placeholder = { Text(hint, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
    )
}

@Composable
private fun ParamSlider(
    label: String,
    value: String,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    Slider(
        value = current,
        onValueChange = onChange,
        valueRange = range,
        steps = steps,
        modifier = Modifier.fillMaxWidth(),
    )
}
