import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:intl/intl.dart';

import '../../../../app/theme/dimens.dart';
import '../../domain/chat_session.dart';
import '../chat_controller.dart';
import '../chat_state.dart';

Future<void> showSessionSheet(BuildContext context) {
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (BuildContext context) => const SessionSheet(),
  );
}

/// 会话列表：切换、删除、新建。
class SessionSheet extends ConsumerWidget {
  const SessionSheet({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final ThemeData theme = Theme.of(context);
    final AsyncValue<ChatState> stateAsync = ref.watch(chatControllerProvider);
    return SizedBox(
      height: MediaQuery.of(context).size.height * 0.6,
      child: stateAsync.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (Object error, StackTrace _) => Center(child: Text('$error')),
        data: (ChatState state) {
          final DateFormat format = DateFormat('MM-dd HH:mm');
          return Column(
            children: <Widget>[
              Padding(
                padding: const EdgeInsets.fromLTRB(
                  LocalLmSpace.xl,
                  0,
                  LocalLmSpace.md,
                  LocalLmSpace.sm,
                ),
                child: Row(
                  children: <Widget>[
                    Text('会话', style: theme.textTheme.titleMedium),
                    const Spacer(),
                    TextButton.icon(
                      onPressed: () {
                        ref.read(chatControllerProvider.notifier).newSession();
                        Navigator.of(context).pop();
                      },
                      icon: const Icon(Icons.add),
                      label: const Text('新建'),
                    ),
                  ],
                ),
              ),
              const Divider(height: 1),
              Expanded(
                child: ListView.builder(
                  itemCount: state.sessions.length,
                  itemBuilder: (BuildContext context, int index) {
                    final ChatSession session = state.sessions[index];
                    final bool active = session.id == state.currentId;
                    return ListTile(
                      selected: active,
                      title: Text(
                        session.title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      subtitle: Text(
                        '${session.messages.length} 条 · '
                        '${format.format(session.updatedAt)}',
                        style: theme.textTheme.labelSmall,
                      ),
                      onTap: () {
                        ref
                            .read(chatControllerProvider.notifier)
                            .select(session.id);
                        Navigator.of(context).pop();
                      },
                      trailing: IconButton(
                        tooltip: '删除会话',
                        icon: const Icon(Icons.delete_outline),
                        onPressed: () async {
                          final bool? ok = await showDialog<bool>(
                            context: context,
                            builder: (BuildContext context) => AlertDialog(
                              title: const Text('删除这个会话？'),
                              content: Text('「${session.title}」的消息会一起删掉，不可恢复。'),
                              actions: <Widget>[
                                TextButton(
                                  onPressed: () =>
                                      Navigator.of(context).pop(false),
                                  child: const Text('取消'),
                                ),
                                FilledButton(
                                  onPressed: () =>
                                      Navigator.of(context).pop(true),
                                  child: const Text('删除'),
                                ),
                              ],
                            ),
                          );
                          if (ok == true) {
                            await ref
                                .read(chatControllerProvider.notifier)
                                .deleteSession(session.id);
                          }
                        },
                      ),
                    );
                  },
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}
