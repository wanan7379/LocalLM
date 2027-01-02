import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app/theme/colors.dart';
import '../../../app/theme/dimens.dart';
import '../../../app/theme/typography.dart';
import '../../../core/net/api_providers.dart';
import '../../../core/net/api_types.dart';
import '../domain/chat_message.dart';
import 'chat_controller.dart';
import 'chat_state.dart';
import 'widgets/chat_bubble.dart';
import 'widgets/chat_composer.dart';
import 'widgets/chat_params_sheet.dart';
import 'widgets/session_sheet.dart';

/// 对话页（P1）：流式收发、思考折叠、Markdown、停止与重试。
class ChatPage extends ConsumerWidget {
  const ChatPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AsyncValue<ChatState> stateAsync = ref.watch(chatControllerProvider);
    final ChatController controller = ref.read(chatControllerProvider.notifier);
    return Scaffold(
      appBar: AppBar(
        title: Text(
          stateAsync.valueOrNull?.current.title ?? '对话',
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
        ),
        actions: <Widget>[
          const _ModelButton(),
          IconButton(
            tooltip: '会话',
            icon: const Icon(Icons.forum_outlined),
            onPressed: () => showSessionSheet(context),
          ),
          IconButton(
            tooltip: '新建会话',
            icon: const Icon(Icons.add_comment_outlined),
            onPressed: controller.newSession,
          ),
          IconButton(
            tooltip: '对话参数',
            icon: const Icon(Icons.tune),
            onPressed: () => showChatParamsSheet(context),
          ),
        ],
      ),
      body: stateAsync.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (Object error, StackTrace _) => _LoadError(
          message: '$error',
          onRetry: () => ref.invalidate(chatControllerProvider),
        ),
        data: (ChatState state) => Column(
          children: <Widget>[
            Expanded(
              child: state.current.messages.isEmpty
                  ? _EmptyChat(
                      onPick: (String text) =>
                          ref.read(chatControllerProvider.notifier).send(text),
                    )
                  : ListView.builder(
                      reverse: true,
                      padding: const EdgeInsets.all(LocalLmSpace.lg),
                      itemCount: state.current.messages.length,
                      itemBuilder: (BuildContext context, int index) {
                        final List<ChatMessage> messages =
                            state.current.messages;
                        return ChatBubble(
                          message: messages[messages.length - 1 - index],
                        );
                      },
                    ),
            ),
            ChatComposer(
              streaming: state.streaming,
              notice: state.notice,
              onSend: (String text) =>
                  ref.read(chatControllerProvider.notifier).send(text),
              onStop: controller.stop,
              onRetry: controller.retry,
              onDismissNotice: controller.clearNotice,
            ),
          ],
        ),
      ),
    );
  }
}

class _ModelButton extends ConsumerWidget {
  const _ModelButton();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final String selected = ref.watch(selectedModelProvider);
    final List<ModelInfo> models =
        ref.watch(modelsProvider).valueOrNull ?? const <ModelInfo>[];
    final ThemeData theme = Theme.of(context);
    return PopupMenuButton<String>(
      tooltip: '选择模型',
      onSelected: (String id) =>
          ref.read(selectedModelProvider.notifier).state = id,
      itemBuilder: (BuildContext context) => <PopupMenuEntry<String>>[
        const PopupMenuItem<String>(
          value: 'local',
          child: Text('自动（网关路由）'),
        ),
        for (final ModelInfo model in models)
          PopupMenuItem<String>(value: model.id, child: Text(model.id)),
      ],
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: LocalLmSpace.sm),
        child: Row(
          children: <Widget>[
            Text(
              selected == 'local' ? '自动' : selected,
              style: LocalLmType.mono(color: theme.colorScheme.onSurface),
            ),
            const Icon(Icons.arrow_drop_down, size: 18),
          ],
        ),
      ),
    );
  }
}

class _EmptyChat extends StatelessWidget {
  const _EmptyChat({required this.onPick});

  final ValueChanged<String> onPick;

  static const List<String> _samples = <String>[
    '用一句话解释量化是什么',
    '帮我把这段文字改得更简洁',
    '介绍一下 llama.cpp 的 mmap',
  ];

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 480),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            Container(
              width: 48,
              height: 48,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                color: const Color(0xFF0F1519),
                borderRadius: BorderRadius.circular(LocalLmRadius.md),
                border: Border.all(color: theme.colorScheme.outline),
              ),
              child: const Text(
                'M',
                style: TextStyle(
                  color: Color(0xFF5AD1A3),
                  fontSize: 24,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            const SizedBox(height: LocalLmSpace.md),
            Text('在本机模型上开始一段对话', style: theme.textTheme.titleMedium),
            const SizedBox(height: LocalLmSpace.xs),
            Text(
              '输入即发送，内容只在你的机器与被连的服务之间流转。',
              textAlign: TextAlign.center,
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
            const SizedBox(height: LocalLmSpace.lg),
            Wrap(
              spacing: LocalLmSpace.sm,
              runSpacing: LocalLmSpace.sm,
              alignment: WrapAlignment.center,
              children: <Widget>[
                for (final String sample in _samples)
                  ActionChip(
                    label: Text(sample),
                    onPressed: () => onPick(sample),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _LoadError extends StatelessWidget {
  const _LoadError({required this.message, required this.onRetry});

  final String message;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(LocalLmSpace.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            Icon(Icons.error_outline, color: status.danger, size: 32),
            const SizedBox(height: LocalLmSpace.md),
            Text(message, textAlign: TextAlign.center),
            const SizedBox(height: LocalLmSpace.lg),
            FilledButton(onPressed: onRetry, child: const Text('重试')),
          ],
        ),
      ),
    );
  }
}
