package io.locallm.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel

private data class Preset(val label: String, val url: String)

private val PRESETS = listOf(
    Preset(
        "Qwen2.5-0.5B·Q4",
        "https://hf-mirror.com/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
    ),
    Preset(
        "Qwen2.5-0.5B·F16",
        "https://hf-mirror.com/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-fp16.gguf",
    ),
    Preset(
        "SmolLM2-135M·F16",
        "https://hf-mirror.com/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-f16.gguf",
    ),
)

@Composable
fun ModelsScreen(vm: AppViewModel) {
    val models by vm.models.collectAsStateWithLifecycle()
    val metas by vm.metas.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()

    var url by rememberSaveable { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importModel(uri)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("模型管理", "下载或导入 gguf 模型；训练会把当前模型当作基座")

        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    "当前模型：${active?.name ?: "未选择"}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "本机 ${Runtime.getRuntime().availableProcessors()} 核 · 可用内存 " +
                        "${Runtime.getRuntime().maxMemory() / 1024 / 1024} MB",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        Column(Modifier.padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PRESETS.forEach { p ->
                    AssistChip(onClick = { url = p.url }, label = { Text(p.label) })
                }
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text("模型下载地址 (gguf)") },
                maxLines = 2,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.downloadModel(url) },
                    enabled = url.isNotBlank() && download == null,
                    modifier = Modifier.weight(1f),
                ) { Text("下载") }
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = download == null,
                    modifier = Modifier.weight(1f),
                ) { Text("从本地导入") }
            }
            download?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        HorizontalDivider()
        Text(
            "已下载模型（${models.size}）",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(models) { m ->
                val meta = metas[m.name]
                val selected = active?.name == m.name
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { vm.useModel(m.file) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (if (selected) "● " else "") + m.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            buildString {
                                append(m.sizeLabel)
                                if (meta != null) {
                                    append(" · ${meta.quantLabel} · ${meta.paramLabel}")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { vm.deleteModel(m.file) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除")
                    }
                }
                HorizontalDivider(Modifier.padding(start = 16.dp))
            }
        }
    }
}
