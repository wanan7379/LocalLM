package io.locallm.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

    var urls by rememberSaveable { mutableStateOf("") }
    var epochs by rememberSaveable { mutableIntStateOf(1) }
    var ctx by rememberSaveable { mutableIntStateOf(512) }

    val meta = active?.let { metas[it.name] }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("URL 训练", "输入若干网页链接，自动抓取内容并在手机本地微调当前基座模型")

        OutlinedTextField(
            value = urls,
            onValueChange = { urls = it },
            modifier = Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 16.dp),
            placeholder = { Text("每行一个链接，例如：\nhttps://example.com/doc1\nhttps://example.com/doc2") },
            label = { Text("训练数据来源（URL）") },
        )

        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                "基座模型：${active?.name ?: "未选择"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (meta != null) {
                Text(
                    "架构 ${meta.architecture} · ${meta.paramLabel} 参数 · ${meta.quantLabel}" +
                        if (meta.isF32) "" else "（训练前会自动转为 F32）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("训练轮数：$epochs", style = MaterialTheme.typography.bodySmall)
            Text("上下文：$ctx", style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Slider(
                value = epochs.toFloat(),
                onValueChange = { epochs = it.roundToInt() },
                valueRange = 1f..5f,
                steps = 3,
                modifier = Modifier.weight(1f),
            )
            Slider(
                value = ctx.toFloat(),
                onValueChange = { ctx = (it / 256).roundToInt() * 256 },
                valueRange = 256f..1024f,
                steps = 2,
                modifier = Modifier.weight(1f),
            )
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Button(
                onClick = { vm.startTraining(urls, epochs, ctx) },
                enabled = !state.busy,
                modifier = Modifier.weight(1f),
            ) { Text(if (state.busy) "训练中…" else "开始训练") }
            OutlinedButton(
                onClick = { vm.cancelTraining() },
                enabled = state.busy,
                modifier = Modifier.padding(start = 8.dp),
            ) { Text("停止") }
        }

        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            LinearProgressIndicator(
                progress = { (state.progress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    state.message.ifBlank { "等待开始" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.stage == TrainManager.Stage.ERROR) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    buildString {
                        append("${state.progress.toInt()}%")
                        state.loss?.let { append("  loss=${"%.4f".format(it)}") }
                        if (state.chars > 0) append("  ${state.chars} 字符")
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        LogBox(
            state.log,
            Modifier.weight(1f).padding(16.dp),
        )
    }
}
