package io.locallm.app.ui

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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.train.TrainManager
import kotlin.math.roundToInt

@Composable
fun TrainScreen(vm: AppViewModel) {
    val state by vm.train.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val metas by vm.metas.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()

    var urls by rememberSaveable { mutableStateOf("") }
    var epochs by rememberSaveable { mutableIntStateOf(1) }
    var ctx by rememberSaveable { mutableIntStateOf(512) }
    var basePath by remember { mutableStateOf<String?>(null) }
    var showBases by remember { mutableStateOf(false) }

    // 默认用对话当前模型，但允许单独挑一个更小的基座
    val base = models.firstOrNull { it.file.absolutePath == basePath }?.file ?: active
    val meta = base?.let { metas[it.name] }
    val linkCount = urls.split('\n', ' ', ',').count { it.trim().startsWith("http") }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "训练",
            "粘贴链接，自动抓取内容并在本机微调当前基座",
            trailing = {
                if (state.busy) Pill("进行中") else Pill("空闲", MaterialTheme.colorScheme.onSurfaceVariant)
            },
        )

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SectionCard(title = "训练数据源", trailing = { Pill("$linkCount 个链接") }) {
                OutlinedTextField(
                    value = urls,
                    onValueChange = { urls = it },
                    modifier = Modifier.fillMaxWidth().height(132.dp),
                    placeholder = { Text("每行一个链接，例如：\nhttps://example.com/doc1\nhttps://example.com/doc2") },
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
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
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
                ParamSlider("训练轮数", "$epochs", epochs.toFloat(), 1f..5f, 3) { epochs = it.roundToInt() }
                ParamSlider("上下文长度", "$ctx", ctx.toFloat(), 256f..1024f, 2) {
                    ctx = (it / 256).roundToInt() * 256
                }
            }

            if (state.pages > 0 || state.chars > 0) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("已抓取页面", "${state.pages}", Modifier.weight(1f))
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
                    onClick = { vm.startTraining(urls, epochs, ctx, base) },
                    enabled = !state.busy && linkCount > 0 && base != null,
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
