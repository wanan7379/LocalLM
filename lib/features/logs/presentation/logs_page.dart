import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:intl/intl.dart';

import '../../../app/theme/colors.dart';
import '../../../app/theme/dimens.dart';
import '../../../app/theme/typography.dart';
import '../../../core/log/ring_log.dart';
import '../../../core/net/api_error.dart';
import '../../../core/net/api_providers.dart';
import '../../../core/net/api_types.dart';

/// 链路日志：本地请求记录 + 服务端 `/v1/logs`。
class LogsPage extends ConsumerWidget {
  const LogsPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final RingLog ring = ref.watch(ringLogProvider);
    return DefaultTabController(
      length: 2,
      child: Scaffold(
        appBar: AppBar(
          title: const Text('链路日志'),
          actions: <Widget>[
            IconButton(
              tooltip: '刷新服务端记录',
              icon: const Icon(Icons.refresh),
              onPressed: () => ref.invalidate(serverLogsProvider),
            ),
            IconButton(
              tooltip: '清空本地记录',
              icon: const Icon(Icons.delete_sweep_outlined),
              onPressed: ring.clear,
            ),
          ],
          bottom: const TabBar(
            tabs: <Widget>[
              Tab(text: '本机请求'),
              Tab(text: '服务端'),
            ],
          ),
        ),
        body: TabBarView(
          children: <Widget>[
            _LocalTab(ring: ring),
            const _ServerTab(),
          ],
        ),
      ),
    );
  }
}

class _LocalTab extends StatelessWidget {
  const _LocalTab({required this.ring});

  final RingLog ring;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    final DateFormat format = DateFormat('MM-dd HH:mm:ss');
    return ListenableBuilder(
      listenable: ring,
      builder: (BuildContext context, Widget? _) {
        if (ring.entries.isEmpty) {
          return const _EmptyHint(
            text: '还没有请求记录。\n连一次服务或发一条消息就会出现。',
          );
        }
        return ListView.separated(
          padding: const EdgeInsets.all(LocalLmSpace.md),
          itemCount: ring.entries.length,
          separatorBuilder: (BuildContext context, int index) =>
              const Divider(height: 1),
          itemBuilder: (BuildContext context, int index) {
            final RingLogEntry entry = ring.entries[index];
            final Color color = switch (entry.level) {
              LogLevel.error => status.danger,
              LogLevel.warn => status.warning,
              LogLevel.debug => theme.colorScheme.onSurfaceVariant,
              LogLevel.info => theme.colorScheme.onSurface,
            };
            return Padding(
              padding: const EdgeInsets.symmetric(vertical: LocalLmSpace.sm),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Text(
                    format.format(entry.time),
                    style: LocalLmType.mono(
                      color: theme.colorScheme.onSurfaceVariant,
                    ),
                  ),
                  const SizedBox(width: LocalLmSpace.md),
                  Expanded(
                    child: Text(
                      entry.message,
                      style: LocalLmType.mono(color: color),
                    ),
                  ),
                ],
              ),
            );
          },
        );
      },
    );
  }
}

class _ServerTab extends ConsumerWidget {
  const _ServerTab();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AsyncValue<List<RequestLogEntry>> logsAsync =
        ref.watch(serverLogsProvider);
    return logsAsync.when(
      loading: () => const Center(child: CircularProgressIndicator()),
      error: (Object error, StackTrace _) => _EmptyHint(
        text: error is ApiException
            ? '${error.friendly}\n\n服务端可能没开鉴权，或版本不支持 /v1/logs。'
            : '$error',
      ),
      data: (List<RequestLogEntry> logs) {
        if (logs.isEmpty) {
          return const _EmptyHint(text: '服务端还没有记录。');
        }
        return ListView.separated(
          padding: const EdgeInsets.all(LocalLmSpace.md),
          itemCount: logs.length,
          separatorBuilder: (BuildContext context, int index) =>
              const Divider(height: 1),
          itemBuilder: (BuildContext context, int index) =>
              _ServerLogRow(entry: logs[index]),
        );
      },
    );
  }
}

class _ServerLogRow extends StatelessWidget {
  const _ServerLogRow({required this.entry});

  final RequestLogEntry entry;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    final DateFormat format = DateFormat('MM-dd HH:mm:ss');
    final Color statusColor = entry.isError ? status.danger : status.success;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: LocalLmSpace.sm),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Row(
            children: <Widget>[
              Text(
                format.format(entry.time),
                style: LocalLmType.mono(
                  color: theme.colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(width: LocalLmSpace.md),
              Text(
                entry.source,
                style: LocalLmType.mono(
                  color: theme.colorScheme.onSurfaceVariant,
                ),
              ),
              const Spacer(),
              Text(
                '${entry.status} · ${entry.ms}ms',
                style: LocalLmType.mono(color: statusColor),
              ),
            ],
          ),
          const SizedBox(height: 2),
          Text(
            '${entry.method} ${entry.path}'
            '${entry.model.isEmpty ? '' : '  →  ${entry.model}'}',
            style: LocalLmType.mono(color: theme.colorScheme.onSurface),
          ),
        ],
      ),
    );
  }
}

class _EmptyHint extends StatelessWidget {
  const _EmptyHint({required this.text});

  final String text;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(LocalLmSpace.xl),
        child: Text(
          text,
          textAlign: TextAlign.center,
          style: theme.textTheme.bodyMedium?.copyWith(
            color: theme.colorScheme.onSurfaceVariant,
          ),
        ),
      ),
    );
  }
}
