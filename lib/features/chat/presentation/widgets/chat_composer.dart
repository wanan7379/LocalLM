import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../../../app/theme/colors.dart';
import '../../../../app/theme/dimens.dart';

/// 输入区：Enter 发送、Shift+Enter 换行，生成中变成「停止」。
class ChatComposer extends StatefulWidget {
  const ChatComposer({
    super.key,
    required this.streaming,
    required this.notice,
    required this.onSend,
    required this.onStop,
    required this.onRetry,
    required this.onDismissNotice,
  });

  final bool streaming;
  final String? notice;
  final ValueChanged<String> onSend;
  final VoidCallback onStop;
  final VoidCallback onRetry;
  final VoidCallback onDismissNotice;

  @override
  State<ChatComposer> createState() => _ChatComposerState();
}

class _ChatComposerState extends State<ChatComposer> {
  final TextEditingController _controller = TextEditingController();
  final FocusNode _focus = FocusNode();

  @override
  void dispose() {
    _controller.dispose();
    _focus.dispose();
    super.dispose();
  }

  void _send() {
    final String text = _controller.text.trim();
    if (text.isEmpty || widget.streaming) {
      return;
    }
    _controller.clear();
    widget.onSend(text);
    _focus.requestFocus();
  }

  void _insertNewline() {
    final TextEditingValue value = _controller.value;
    final TextSelection selection = value.selection;
    if (!selection.isValid) {
      _controller.text = '${value.text}\n';
      return;
    }
    final String next = value.text.replaceRange(
      selection.start,
      selection.end,
      '\n',
    );
    _controller.value = TextEditingValue(
      text: next,
      selection: TextSelection.collapsed(offset: selection.start + 1),
    );
  }

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final bool canSend = _controller.text.trim().isNotEmpty;
    return Container(
      decoration: BoxDecoration(
        color: theme.colorScheme.surface,
        border:
            Border(top: BorderSide(color: theme.colorScheme.outlineVariant)),
      ),
      padding: const EdgeInsets.fromLTRB(
        LocalLmSpace.md,
        LocalLmSpace.sm,
        LocalLmSpace.md,
        LocalLmSpace.md,
      ),
      child: SafeArea(
        top: false,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            if (widget.notice != null) ...<Widget>[
              _NoticeBar(
                message: widget.notice!,
                onRetry: widget.onRetry,
                onDismiss: widget.onDismissNotice,
              ),
              const SizedBox(height: LocalLmSpace.sm),
            ],
            Row(
              crossAxisAlignment: CrossAxisAlignment.end,
              children: <Widget>[
                Expanded(
                  child: CallbackShortcuts(
                    bindings: <ShortcutActivator, VoidCallback>{
                      const SingleActivator(LogicalKeyboardKey.enter): _send,
                      const SingleActivator(
                        LogicalKeyboardKey.enter,
                        shift: true,
                      ): _insertNewline,
                    },
                    child: TextField(
                      controller: _controller,
                      focusNode: _focus,
                      minLines: 1,
                      maxLines: 6,
                      textInputAction: TextInputAction.send,
                      onChanged: (String _) => setState(() {}),
                      onSubmitted: (String value) => _send(),
                      decoration: const InputDecoration(
                        hintText: '问点什么…（Enter 发送，Shift+Enter 换行）',
                        border: OutlineInputBorder(),
                        isDense: true,
                        contentPadding: EdgeInsets.symmetric(
                          horizontal: LocalLmSpace.md,
                          vertical: LocalLmSpace.md,
                        ),
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: LocalLmSpace.sm),
                widget.streaming
                    ? IconButton.filledTonal(
                        tooltip: '停止生成',
                        onPressed: widget.onStop,
                        icon: const Icon(Icons.stop),
                      )
                    : IconButton.filled(
                        tooltip: '发送',
                        onPressed: canSend ? _send : null,
                        icon: const Icon(Icons.arrow_upward),
                      ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _NoticeBar extends StatelessWidget {
  const _NoticeBar({
    required this.message,
    required this.onRetry,
    required this.onDismiss,
  });

  final String message;
  final VoidCallback onRetry;
  final VoidCallback onDismiss;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    return Container(
      padding: const EdgeInsets.symmetric(
        horizontal: LocalLmSpace.md,
        vertical: LocalLmSpace.sm,
      ),
      decoration: BoxDecoration(
        color: status.danger.withOpacity(0.12),
        border: Border.all(color: status.danger.withOpacity(0.4)),
        borderRadius: BorderRadius.circular(LocalLmRadius.sm),
      ),
      child: Row(
        children: <Widget>[
          Expanded(
            child: Text(
              message,
              style: theme.textTheme.bodySmall?.copyWith(color: status.danger),
            ),
          ),
          TextButton(onPressed: onRetry, child: const Text('重试')),
          IconButton(
            tooltip: '关闭提示',
            icon: const Icon(Icons.close, size: 16),
            onPressed: onDismiss,
          ),
        ],
      ),
    );
  }
}
