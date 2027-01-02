import 'package:flutter/material.dart';
import 'package:flutter_markdown_plus/flutter_markdown_plus.dart';

import '../../../../app/theme/colors.dart';
import '../../../../app/theme/dimens.dart';
import '../../../../app/theme/typography.dart';
import '../../domain/chat_message.dart';

/// 一条消息。用户右对齐带底色；助手左对齐、只用一条竖线，正文走 Markdown。
class ChatBubble extends StatelessWidget {
  const ChatBubble({super.key, required this.message});

  final ChatMessage message;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    if (message.role == ChatRole.user) {
      return Align(
        alignment: Alignment.centerRight,
        child: Container(
          constraints:
              const BoxConstraints(maxWidth: LocalLmSize.readingMaxWidth),
          margin: const EdgeInsets.only(
            left: LocalLmSpace.xl,
            bottom: LocalLmSpace.md,
          ),
          padding: const EdgeInsets.all(LocalLmSpace.md),
          decoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHigh,
            borderRadius: BorderRadius.circular(LocalLmRadius.md),
          ),
          child: SelectableText(
            message.content,
            style: theme.textTheme.bodyMedium,
          ),
        ),
      );
    }
    return Container(
      constraints: const BoxConstraints(maxWidth: LocalLmSize.readingMaxWidth),
      margin: const EdgeInsets.only(bottom: LocalLmSpace.lg),
      padding: const EdgeInsets.only(left: LocalLmSpace.md),
      decoration: BoxDecoration(
        border: Border(
          left: BorderSide(color: theme.colorScheme.outline, width: 2),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          if (message.reasoning.isNotEmpty)
            ThinkingBlock(reasoning: message.reasoning),
          if (message.content.isEmpty && message.isStreaming)
            const _GeneratingHint()
          else
            MarkdownBody(
              data: message.content,
              selectable: true,
              styleSheet: markdownStyle(context),
            ),
          if (message.isStreaming && message.content.isNotEmpty)
            const Padding(
              padding: EdgeInsets.only(top: LocalLmSpace.xs),
              child: _GeneratingHint(),
            ),
        ],
      ),
    );
  }
}

/// 思考块：默认折叠，展开后等宽小字。
class ThinkingBlock extends StatefulWidget {
  const ThinkingBlock({super.key, required this.reasoning});

  final String reasoning;

  @override
  State<ThinkingBlock> createState() => _ThinkingBlockState();
}

class _ThinkingBlockState extends State<ThinkingBlock> {
  bool _open = false;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        InkWell(
          onTap: () => setState(() => _open = !_open),
          borderRadius: BorderRadius.circular(LocalLmRadius.sm),
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: LocalLmSpace.xs),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: <Widget>[
                Icon(
                  _open ? Icons.expand_less : Icons.expand_more,
                  size: 16,
                  color: status.warning,
                ),
                const SizedBox(width: LocalLmSpace.xs),
                Text(
                  '思考 · ${widget.reasoning.length} 字',
                  style: theme.textTheme.labelSmall?.copyWith(
                    color: status.warning,
                  ),
                ),
              ],
            ),
          ),
        ),
        if (_open)
          Container(
            width: double.infinity,
            margin: const EdgeInsets.only(bottom: LocalLmSpace.sm),
            padding: const EdgeInsets.all(LocalLmSpace.sm),
            decoration: BoxDecoration(
              color: theme.colorScheme.surfaceContainer,
              borderRadius: BorderRadius.circular(LocalLmRadius.sm),
              border: Border(
                left: BorderSide(color: status.warning, width: 2),
              ),
            ),
            child: SelectableText(
              widget.reasoning,
              style: LocalLmType.mono(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ),
      ],
    );
  }
}

class _GeneratingHint extends StatelessWidget {
  const _GeneratingHint();

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: <Widget>[
        SizedBox(
          width: 12,
          height: 12,
          child: CircularProgressIndicator(
            strokeWidth: 1.5,
            color: theme.colorScheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(width: LocalLmSpace.sm),
        Text(
          '生成中…',
          style: theme.textTheme.labelSmall?.copyWith(
            color: theme.colorScheme.onSurfaceVariant,
          ),
        ),
      ],
    );
  }
}

/// Markdown 样式：与 UI 规范一致（代码等宽、描边、无重阴影）。
MarkdownStyleSheet markdownStyle(BuildContext context) {
  final ThemeData theme = Theme.of(context);
  final TextTheme text = theme.textTheme;
  final ColorScheme scheme = theme.colorScheme;
  final MarkdownStyleSheet base = MarkdownStyleSheet.fromTheme(theme);
  return base.copyWith(
    p: text.bodyMedium,
    h1: text.headlineSmall?.copyWith(fontSize: 20, height: 1.4),
    h2: text.titleMedium?.copyWith(fontSize: 17, height: 1.4),
    h3: text.titleMedium,
    listBullet: text.bodyMedium,
    blockquote: text.bodyMedium?.copyWith(color: scheme.onSurfaceVariant),
    blockquoteDecoration: BoxDecoration(
      border: Border(left: BorderSide(color: scheme.outline, width: 2)),
    ),
    blockquotePadding: const EdgeInsets.only(left: LocalLmSpace.md),
    code: LocalLmType.mono(color: scheme.onSurface).copyWith(
      backgroundColor: scheme.surfaceContainerHigh,
    ),
    codeblockDecoration: BoxDecoration(
      color: scheme.surfaceContainerHigh,
      borderRadius: BorderRadius.circular(LocalLmRadius.sm),
      border: Border.all(color: scheme.outline),
    ),
    codeblockPadding: const EdgeInsets.all(LocalLmSpace.md),
    tableBorder: TableBorder.all(color: scheme.outline, width: 1),
    tableCellsPadding: const EdgeInsets.all(LocalLmSpace.sm),
    horizontalRuleDecoration: BoxDecoration(
      border: Border(top: BorderSide(color: scheme.outlineVariant)),
    ),
  );
}
