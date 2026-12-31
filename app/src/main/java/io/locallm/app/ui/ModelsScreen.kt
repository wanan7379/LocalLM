package io.locallm.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.locallm.app.AppViewModel
import io.locallm.app.engine.ModelInfo
import io.locallm.app.engine.ModelMeta
import io.locallm.app.update.UpdateManager

private enum class Cat(val label: String) {
    ALL("全部"),
    LIGHT("轻量"),
    MAIN("主力"),
    LARGE("更大"),
    VISION("视觉"),
    AUDIO("音频"),
    SPECIAL("代码/推理"),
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
    val mmproj: String? = null,
) {
    val url: String get() = "https://hf-mirror.com/$repo/resolve/main/$file"
    val mmprojUrl: String? get() = mmproj?.let { "https://hf-mirror.com/$repo/resolve/main/$it" }
    val sizeLabel: String get() = if (sizeMb >= 1024) String.format("%.2f GB", sizeMb / 1024.0) else "$sizeMb MB"
}

private fun it(
    name: String, repo: String, file: String, params: String, quant: String,
    sizeMb: Int, cat: Cat, train: Train = Train.NONE, mmproj: String? = null,
) = CatalogItem(name, repo, file, params, quant, sizeMb, cat, train, mmproj)

private val CATALOG = listOf(
    it("SmolLM2-135M", "bartowski/SmolLM2-135M-Instruct-GGUF", "SmolLM2-135M-Instruct-Q4_K_M.gguf", "135M", "Q4_K_M", 101, Cat.LIGHT),
    it("SmolLM2-135M", "bartowski/SmolLM2-135M-Instruct-GGUF", "SmolLM2-135M-Instruct-f16.gguf", "135M", "F16", 258, Cat.LIGHT, Train.OK),
    it("SmolLM2-360M", "bartowski/SmolLM2-360M-Instruct-GGUF", "SmolLM2-360M-Instruct-Q4_K_M.gguf", "360M", "Q4_K_M", 258, Cat.LIGHT),
    it("SmolLM2-360M", "bartowski/SmolLM2-360M-Instruct-GGUF", "SmolLM2-360M-Instruct-f16.gguf", "360M", "F16", 692, Cat.LIGHT, Train.HEAVY),
    it("Qwen3-0.6B", "unsloth/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q4_K_M.gguf", "0.6B", "Q4_K_M", 378, Cat.LIGHT),
    it("Qwen2.5-0.5B", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf", "0.5B", "Q4_K_M", 469, Cat.MAIN),
    it("Qwen2.5-0.5B", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-fp16.gguf", "0.5B", "F16", 1208, Cat.MAIN, Train.HEAVY),
    it("Qwen2.5-1.5B", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "1.5B", "Q4_K_M", 1066, Cat.MAIN),
    it("Qwen2.5-1.5B", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-fp16.gguf", "1.5B", "F16", 3395, Cat.MAIN),
    it("Llama-3.2-1B", "bartowski/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-Q4_K_M.gguf", "1B", "Q4_K_M", 770, Cat.MAIN),
    it("Llama-3.2-1B", "unsloth/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-F16.gguf", "1B", "F16", 2365, Cat.MAIN),
    it("gemma-2-2b-it", "bartowski/gemma-2-2b-it-GGUF", "gemma-2-2b-it-Q4_K_M.gguf", "2B", "Q4_K_M", 1629, Cat.LARGE),
    it("Llama-3.2-3B", "bartowski/Llama-3.2-3B-Instruct-GGUF", "Llama-3.2-3B-Instruct-Q4_K_M.gguf", "3B", "Q4_K_M", 1926, Cat.LARGE),
    it("Qwen2.5-3B", "Qwen/Qwen2.5-3B-Instruct-GGUF", "qwen2.5-3b-instruct-q4_k_m.gguf", "3B", "Q4_K_M", 2007, Cat.LARGE),
    it("Qwen2.5-Coder-1.5B", "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF", "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf", "1.5B", "Q4_K_M", 1066, Cat.SPECIAL),
    it("DeepSeek-R1-1.5B", "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF", "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf", "1.5B", "Q4_K_M", 1066, Cat.SPECIAL),

    // 视觉（多模态，需要 mmproj）
    it("SmolVLM-256M", "ggml-org/SmolVLM-256M-Instruct-GGUF", "SmolVLM-256M-Instruct-Q8_0.gguf", "256M", "Q8_0", 167, Cat.VISION, mmproj = "mmproj-SmolVLM-256M-Instruct-Q8_0.gguf"),
    it("SmolVLM-500M", "ggml-org/SmolVLM-500M-Instruct-GGUF", "SmolVLM-500M-Instruct-Q8_0.gguf", "500M", "Q8_0", 417, Cat.VISION, mmproj = "mmproj-SmolVLM-500M-Instruct-Q8_0.gguf"),
    it("SmolVLM2-2.2B", "ggml-org/SmolVLM2-2.2B-Instruct-GGUF", "SmolVLM2-2.2B-Instruct-Q4_K_M.gguf", "2.2B", "Q4_K_M", 1061, Cat.VISION, mmproj = "mmproj-SmolVLM2-2.2B-Instruct-Q8_0.gguf"),

    // 音频（语音理解 + 转写，需要 ≥4GB 空闲内存）
    it("Voxtral-Mini-3B", "ggml-org/Voxtral-Mini-3B-2507-GGUF", "Voxtral-Mini-3B-2507-Q4_K_M.gguf", "3B", "Q4_K_M", 2358, Cat.AUDIO, mmproj = "mmproj-Voxtral-Mini-3B-2507-Q8_0.gguf"),
)

private val WHISPER_MODELS = listOf(
    Triple("tiny", "ggml-tiny.bin", 75),
    Triple("base", "ggml-base.bin", 142),
    Triple("small", "ggml-small.bin", 466),
)

private fun whisperUrl(file: String) =
    "https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/$file"

@Composable
fun ModelsScreen(vm: AppViewModel) {
    val models by vm.models.collectAsStateWithLifecycle()
    val metas by vm.metas.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()
    val whisper by vm.whisperModels.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (update.phase == UpdateManager.Phase.IDLE) vm.checkUpdate()
    }

    var url by rememberSaveable { mutableStateOf("") }
    var catName by rememberSaveable { mutableStateOf(Cat.ALL.name) }
    val cat = runCatching { Cat.valueOf(catName) }.getOrDefault(Cat.ALL)
    val shown = remember(cat) { CATALOG.filter { cat == Cat.ALL || it.cat == cat } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importModel(uri)
    }

    LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            ScreenHeader(
                "模型",
                "内置 ${CATALOG.size} 个常用 gguf，下载后点选即用",
                trailing = { Pill("${models.size} 个已下载") },
            )
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SectionCard(title = "当前模型") {
                    Text(
                        active?.name ?: "未选择",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (active == null) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "${device.cores} 核 · 可用 %.1f / 共 %.1f GB".format(device.availGb, device.totalGb),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                SectionCard(title = "版本与更新") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "LocalLM ${vm.appVersion}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Pill(
                            when (update.phase) {
                                UpdateManager.Phase.AVAILABLE -> "有新版本"
                                UpdateManager.Phase.DOWNLOADING -> "${update.progress}%"
                                UpdateManager.Phase.READY -> "待安装"
                                UpdateManager.Phase.ERROR -> "失败"
                                else -> "GitHub Releases"
                            },
                            if (update.phase == UpdateManager.Phase.ERROR) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        when (update.phase) {
                            UpdateManager.Phase.IDLE -> "从 GitHub Releases 检查更新"
                            UpdateManager.Phase.CHECKING -> "检查中…"
                            UpdateManager.Phase.LATEST -> "已是最新版本"
                            UpdateManager.Phase.AVAILABLE ->
                                "最新 ${update.release?.tag ?: ""}：可下载 APK 直接覆盖安装"
                            UpdateManager.Phase.DOWNLOADING -> "下载中 ${update.progress}%"
                            UpdateManager.Phase.READY -> "APK 已下载，点「安装」交给系统安装器"
                            UpdateManager.Phase.ERROR -> update.message ?: "检查失败"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (update.phase == UpdateManager.Phase.ERROR) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    update.message?.takeIf {
                        update.phase == UpdateManager.Phase.READY
                    }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { vm.checkUpdate() },
                            enabled = update.phase != UpdateManager.Phase.CHECKING &&
                                update.phase != UpdateManager.Phase.DOWNLOADING,
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("检查更新") }
                        when (update.phase) {
                            UpdateManager.Phase.AVAILABLE, UpdateManager.Phase.READY ->
                                Button(
                                    onClick = { vm.installUpdate() },
                                    shape = RoundedCornerShape(10.dp),
                                ) { Text(if (update.phase == UpdateManager.Phase.READY) "安装" else "下载并安装") }

                            UpdateManager.Phase.DOWNLOADING ->
                                Button(onClick = {}, enabled = false, shape = RoundedCornerShape(10.dp)) {
                                    Text("下载中 ${update.progress}%")
                                }

                            else -> TextButton(onClick = { vm.openReleasePage() }) { Text("发布页") }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SectionCard(title = "自定义下载") {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://…/model.gguf") },
                        shape = RoundedCornerShape(12.dp),
                        maxLines = 2,
                    )
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.downloadModel(url) },
                            enabled = url.isNotBlank() && download == null,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("下载") }
                        OutlinedButton(
                            onClick = { picker.launch(arrayOf("*/*")) },
                            enabled = download == null,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("本地导入") }
                    }
                    download?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                SectionCard(title = "语音转写（whisper）") {
                    Text(
                        if (whisper.isEmpty()) "下载一个几十 MB 的小模型，语音转文字就不用加载 3B 大模型"
                        else "已就绪：" + whisper.joinToString { it.name },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    WHISPER_MODELS.forEach { (label, file, mb) ->
                        val have = whisper.any { it.name == file }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "$label · $mb MB",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (have) {
                                Pill("已下载")
                            } else {
                                OutlinedButton(
                                    onClick = { vm.downloadWhisper(whisperUrl(file)) },
                                    enabled = download == null,
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                                ) { Text("下载", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(14.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(Cat.entries.toList()) { c ->
                    FilterChip(
                        selected = c == cat,
                        onClick = { catName = c.name },
                        label = { Text(c.label) },
                        shape = RoundedCornerShape(50),
                    )
                }
            }
        }

        item {
            SectionLabel("可选模型 · ${shown.size}")
        }

        items(shown) { entry ->
            CatalogRow(
                entry = entry,
                downloaded = models.firstOrNull { it.name == entry.file },
                busy = download != null,
                onDownload = { vm.downloadModel(entry.url, entry.mmprojUrl) },
                onUse = { vm.useModel(it.file) },
            )
        }

        item {
            HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
            SectionLabel("已下载 · ${models.size}")
        }

        if (models.isEmpty()) {
            item {
                EmptyHint("📦", "还没有本地模型", "从上面的目录下载一个，或从本地导入 gguf")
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
                Box(
                    Modifier.size(8.dp).background(
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    ),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        m.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        buildString {
                            append(m.sizeLabel)
                            val q = ModelMeta.quantLabel(m.name, meta)
                            if (q.isNotBlank()) append(" · $q")
                            val p = meta?.paramLabel ?: m.params
                            if (p.isNotBlank()) append(" · $p")
                            if (m.vision) append(" · 视觉")
                            append(if (meta?.isF32 == true || m.trainable) " · 可训练" else " · 仅推理")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { vm.deleteModel(m.file) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(Modifier.padding(start = 36.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
    )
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
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                entry.params,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.name, style = MaterialTheme.typography.bodyMedium)
                if (entry.mmproj != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (entry.cat == Cat.AUDIO) "音频" else "视觉",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                                RoundedCornerShape(50),
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                if (entry.train.label != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        entry.train.label!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                RoundedCornerShape(50),
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                "${entry.quant} · ${entry.sizeLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            downloaded != null -> TextButton(onClick = { onUse(downloaded) }) { Text("使用") }
            busy -> TextButton(onClick = {}, enabled = false) { Text("等待") }
            else -> FilledTonalIconButton(onClick = onDownload, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Download, contentDescription = "下载 ${entry.name}", modifier = Modifier.size(18.dp))
            }
        }
    }
}
