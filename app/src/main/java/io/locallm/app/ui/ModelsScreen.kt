package io.locallm.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.locallm.app.engine.ModelInfo

private enum class Cat(val label: String) {
    ALL("全部"),
    LIGHT("轻量 ≤400M"),
    MAIN("主力 0.5–1.5B"),
    LARGE("更大 2–3B"),
    SPECIAL("代码 / 推理"),
}

private enum class Train(val label: String?) {
    NONE(null),
    HEAVY("可训练·需大内存"),
    OK("可训练"),
}

private data class CatalogItem(
    val name: String,
    val repo: String,
    val file: String,
    val params: String,
    val quant: String,
    val sizeMb: Int,
    val cat: Cat,
    val train: Train,
) {
    val url: String get() = "https://hf-mirror.com/$repo/resolve/main/$file"
    val sizeLabel: String get() = if (sizeMb >= 1024) String.format("%.2f GB", sizeMb / 1024.0) else "$sizeMb MB"
}

private fun item(
    name: String, repo: String, file: String, params: String, quant: String,
    sizeMb: Int, cat: Cat, train: Train = Train.NONE,
) = CatalogItem(name, repo, file, params, quant, sizeMb, cat, train)

private val CATALOG = listOf(
    // 轻量：小内存 / 快速训练
    item("SmolLM2-135M", "bartowski/SmolLM2-135M-Instruct-GGUF", "SmolLM2-135M-Instruct-Q4_K_M.gguf", "135M", "Q4_K_M", 101, Cat.LIGHT),
    item("SmolLM2-135M", "bartowski/SmolLM2-135M-Instruct-GGUF", "SmolLM2-135M-Instruct-f16.gguf", "135M", "F16", 258, Cat.LIGHT, Train.OK),
    item("SmolLM2-360M", "bartowski/SmolLM2-360M-Instruct-GGUF", "SmolLM2-360M-Instruct-Q4_K_M.gguf", "360M", "Q4_K_M", 258, Cat.LIGHT),
    item("SmolLM2-360M", "bartowski/SmolLM2-360M-Instruct-GGUF", "SmolLM2-360M-Instruct-f16.gguf", "360M", "F16", 692, Cat.LIGHT, Train.HEAVY),
    item("Qwen3-0.6B", "unsloth/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q4_K_M.gguf", "0.6B", "Q4_K_M", 378, Cat.LIGHT),

    // 主力：手机日常可用
    item("Qwen2.5-0.5B-Instruct", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf", "0.5B", "Q4_K_M", 469, Cat.MAIN),
    item("Qwen2.5-0.5B-Instruct", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-fp16.gguf", "0.5B", "F16", 1208, Cat.MAIN, Train.HEAVY),
    item("Qwen2.5-1.5B-Instruct", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "1.5B", "Q4_K_M", 1066, Cat.MAIN),
    item("Qwen2.5-1.5B-Instruct", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-fp16.gguf", "1.5B", "F16", 3395, Cat.MAIN),
    item("Llama-3.2-1B-Instruct", "bartowski/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-Q4_K_M.gguf", "1B", "Q4_K_M", 770, Cat.MAIN),
    item("Llama-3.2-1B-Instruct", "unsloth/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-F16.gguf", "1B", "F16", 2365, Cat.MAIN),

    // 更大
    item("gemma-2-2b-it", "bartowski/gemma-2-2b-it-GGUF", "gemma-2-2b-it-Q4_K_M.gguf", "2B", "Q4_K_M", 1629, Cat.LARGE),
    item("Llama-3.2-3B-Instruct", "bartowski/Llama-3.2-3B-Instruct-GGUF", "Llama-3.2-3B-Instruct-Q4_K_M.gguf", "3B", "Q4_K_M", 1926, Cat.LARGE),
    item("Qwen2.5-3B-Instruct", "Qwen/Qwen2.5-3B-Instruct-GGUF", "qwen2.5-3b-instruct-q4_k_m.gguf", "3B", "Q4_K_M", 2007, Cat.LARGE),

    // 专项
    item("Qwen2.5-Coder-1.5B", "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF", "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf", "1.5B", "Q4_K_M", 1066, Cat.SPECIAL),
    item("DeepSeek-R1-Distill-Qwen-1.5B", "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF", "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf", "1.5B", "Q4_K_M", 1066, Cat.SPECIAL),
)

@Composable
fun ModelsScreen(vm: AppViewModel) {
    val models by vm.models.collectAsStateWithLifecycle()
    val metas by vm.metas.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()

    var url by rememberSaveable { mutableStateOf("") }
    var catName by rememberSaveable { mutableStateOf(Cat.ALL.name) }
    val cat = runCatching { Cat.valueOf(catName) }.getOrDefault(Cat.ALL)
    val shown = remember(cat) { CATALOG.filter { cat == Cat.ALL || it.cat == cat } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importModel(uri)
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            ScreenHeader(
                "模型管理",
                "内置 ${CATALOG.size} 个常用 gguf；下载后点一下即切换，训练会把当前模型当作基座",
            )
        }

        item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("当前模型：${active?.name ?: "未选择"}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "本机 ${device.cores} 核 · 内存 可用 %.1f / 共 %.1f GB".format(device.availGb, device.totalGb),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("自定义模型地址（gguf）") },
                    placeholder = { Text("https://…/model.gguf") },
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
                if (download != null) {
                    Text(
                        download!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(Cat.entries.toList()) { c ->
                    FilterChip(
                        selected = c == cat,
                        onClick = { catName = c.name },
                        label = { Text(c.label) },
                    )
                }
            }
        }

        item {
            Text(
                "可选模型（${shown.size}）",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )
        }

        items(shown) { entry ->
            CatalogRow(
                entry = entry,
                downloaded = models.firstOrNull { it.name == entry.file },
                busy = download != null,
                onDownload = { vm.downloadModel(entry.url) },
                onUse = { vm.useModel(it.file) },
            )
        }

        item {
            HorizontalDivider(Modifier.padding(top = 12.dp))
            Text(
                "已下载模型（${models.size}）",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            )
        }

        if (models.isEmpty()) {
            item {
                Text(
                    "还没有模型，先从上面下载一个",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        items(models) { m ->
            val meta = metas[m.name]
            val selected = active?.name == m.name
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.useModel(m.file) }
                    .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (selected) "● " else "") + m.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        buildString {
                            append(m.sizeLabel)
                            if (meta != null) append(" · ${meta.quantLabel} · ${meta.paramLabel}")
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

@Composable
private fun CatalogRow(
    entry: CatalogItem,
    downloaded: ModelInfo?,
    busy: Boolean,
    onDownload: () -> Unit,
    onUse: (ModelInfo) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${entry.params} · ${entry.quant} · ${entry.sizeLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.train.label != null) {
            AssistChip(
                onClick = {},
                label = {
                    Text(entry.train.label!!, style = MaterialTheme.typography.labelSmall)
                },
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        when {
            downloaded != null -> TextButton(onClick = { onUse(downloaded) }) { Text("使用") }
            busy -> TextButton(onClick = {}, enabled = false) { Text("等待") }
            else -> IconButton(onClick = onDownload) {
                Icon(Icons.Filled.Download, contentDescription = "下载 ${entry.name}")
            }
        }
    }
}
