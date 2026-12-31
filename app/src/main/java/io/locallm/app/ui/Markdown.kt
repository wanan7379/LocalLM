package io.locallm.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 轻量 Markdown 渲染：代码块、标题、列表、引用、加粗/斜体/行内代码、表格（等宽对齐）。
 * 不引第三方库，避免依赖与版本冲突。
 */
private sealed interface Block {
    data class Code(val lang: String, val code: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Bullet(val indent: Int, val text: String) : Block
    data class Quote(val text: String) : Block
    data class Para(val text: String) : Block
    data class Table(val lines: List<String>) : Block
}

private fun parse(md: String): List<Block> {
    val out = ArrayList<Block>()
    val lines = md.replace("\r\n", "\n").split("\n")
    var i = 0
    val para = StringBuilder()

    fun flushPara() {
        if (para.isNotBlank()) {
            out.add(Block.Para(para.toString().trim()))
            para.clear()
        }
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()

        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                code.append(lines[i]).append('\n')
                i++
            }
            i++ // 跳过结束的 ```
            out.add(Block.Code(lang, code.toString().trimEnd('\n')))
            continue
        }

        when {
            trimmed.isEmpty() -> {
                flushPara()
                i++
            }

            trimmed.matches(Regex("^#{1,6}\\s+.*")) -> {
                flushPara()
                val level = trimmed.takeWhile { it == '#' }.length
                out.add(Block.Heading(level, trimmed.drop(level).trim()))
                i++
            }

            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                flushPara()
                val indent = (line.length - trimmed.length) / 2
                out.add(Block.Bullet(indent, trimmed.drop(2).trim()))
                i++
            }

            trimmed.matches(Regex("^\\d+[.)]\\s+.*")) -> {
                flushPara()
                val num = trimmed.takeWhile { it.isDigit() }
                out.add(Block.Bullet(0, num + ". " + trimmed.drop(num.length).trimStart(' ', '.', ')')))
                i++
            }

            trimmed.startsWith("> ") -> {
                flushPara()
                out.add(Block.Quote(trimmed.drop(2)))
                i++
            }

            trimmed.startsWith("|") && trimmed.endsWith("|") -> {
                flushPara()
                val rows = ArrayList<String>()
                while (i < lines.size) {
                    val t = lines[i].trim()
                    if (t.startsWith("|") && t.endsWith("|")) {
                        if (!t.matches(Regex("^[|:\\-\\s]+$"))) rows.add(t)
                        i++
                    } else break
                }
                out.add(Block.Table(rows))
            }

            else -> {
                para.append(line).append('\n')
                i++
            }
        }
    }
    flushPara()
    return out
}

@Composable
fun MarkdownText(
    md: String,
    color: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(md) { parse(md) }
    val mono = FontFamily.Monospace
    val accent = MaterialTheme.colorScheme.primary

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is Block.Code -> CodeBlock(b.lang, b.code)

                is Block.Heading -> Text(
                    inlineMd(b.text, color, accent),
                    style = when (b.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                    },
                    modifier = Modifier.padding(top = 4.dp),
                )

                is Block.Bullet -> Row(Modifier.padding(start = (b.indent * 12).dp)) {
                    val numbered = b.text.matches(Regex("^\\d+\\..*"))
                    if (!numbered) Text("•", color = color, modifier = Modifier.padding(end = 6.dp))
                    Text(inlineMd(b.text, color, accent), style = MaterialTheme.typography.bodyMedium)
                }

                is Block.Quote -> Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        inlineMd(b.text, MaterialTheme.colorScheme.onSurfaceVariant, accent),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                is Block.Table -> Text(
                    b.lines.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono, fontSize = 12.sp),
                    color = color,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(8.dp)
                        .horizontalScroll(rememberScrollState()),
                )

                is Block.Para -> Text(
                    inlineMd(b.text, color, accent),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF1E2228), RoundedCornerShape(10.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                lang.ifBlank { "code" },
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF9AA4B2),
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(code))
                    Toast.makeText(ctx, "已复制代码", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.height(30.dp),
            ) {
                Icon(
                    Icons.Filled.ContentCopy,
                    contentDescription = "复制",
                    tint = Color(0xFF9AA4B2),
                    modifier = Modifier.height(14.dp),
                )
            }
        }
        Text(
            code,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            ),
            color = Color(0xFFE6E6E6),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
        )
    }
}

/** 下划线斜体要求两侧是词边界，避免把 sum_two_numbers 这类标识符当成斜体 */
private fun isWordStart(s: String, i: Int): Boolean =
    i == 0 || s[i - 1].isWhitespace() || s[i - 1] in "（(【[，,。:："

private fun isWordEnd(s: String, i: Int): Boolean =
    i == s.lastIndex || s[i + 1].isWhitespace() || s[i + 1] in "）)】]，,。.！!？?:：;；"

/** 行内语法：**粗**、*斜*、`code`、[文字](链接) */
private fun inlineMd(text: String, color: Color, accent: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    val mono = FontFamily.Monospace
    while (i < text.length) {
        val rest = text.substring(i)
        when {
            rest.startsWith("**") -> {
                val end = text.indexOf("**", i + 2)
                if (end > 0) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(rest[0]); i++
                }
            }

            rest.startsWith("`") -> {
                val end = text.indexOf('`', i + 1)
                if (end > 0) {
                    withStyle(
                        SpanStyle(
                            fontFamily = mono,
                            fontSize = 12.5.sp,
                            background = Color(0x22808080),
                        ),
                    ) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else {
                    append(rest[0]); i++
                }
            }

            rest.startsWith("[") -> {
                val mid = text.indexOf("](", i)
                val end = if (mid > 0) text.indexOf(')', mid) else -1
                if (mid > 0 && end > 0) {
                    withStyle(SpanStyle(color = accent)) {
                        append(text.substring(i + 1, mid))
                    }
                    i = end + 1
                } else {
                    append(rest[0]); i++
                }
            }

            rest.startsWith("*") || (rest.startsWith("_") && isWordStart(text, i)) -> {
                val mark = rest[0]
                val end = text.indexOf(mark, i + 1)
                if (end > 0 && (mark == '*' || isWordEnd(text, end))) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(rest[0]); i++
                }
            }

            else -> {
                append(rest[0]); i++
            }
        }
    }
}
