import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app/theme/colors.dart';
import '../../../app/theme/dimens.dart';
import '../../../app/theme/typography.dart';
import '../../../core/net/api_error.dart';
import '../../../core/net/api_providers.dart';
import '../../../core/net/api_types.dart';

/// 模型页（P1 只读）：展示运行中实例及其能力元数据。
class ModelsPage extends ConsumerWidget {
  const ModelsPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final AsyncValue<List<ModelInfo>> modelsAsync = ref.watch(modelsProvider);
    return Scaffold(
      appBar: AppBar(
        title: const Text('模型'),
        actions: <Widget>[
          IconButton(
            tooltip: '刷新',
            icon: const Icon(Icons.refresh),
            onPressed: () => ref.invalidate(modelsProvider),
          ),
        ],
      ),
      body: modelsAsync.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (Object error, StackTrace _) => _ErrorState(
          message: error is ApiException ? error.friendly : '$error',
          onRetry: () => ref.invalidate(modelsProvider),
        ),
        data: (List<ModelInfo> models) {
          if (models.isEmpty) {
            return const _EmptyState();
          }
          return RefreshIndicator(
            onRefresh: () async {
              ref.invalidate(modelsProvider);
              await ref.read(modelsProvider.future);
            },
            child: ListView.separated(
              padding: const EdgeInsets.all(LocalLmSpace.lg),
              itemCount: models.length,
              separatorBuilder: (BuildContext context, int index) =>
                  const SizedBox(height: LocalLmSpace.md),
              itemBuilder: (BuildContext context, int index) => _ModelCard(
                model: models[index],
                onTap: () => _showDetail(context, models[index]),
              ),
            ),
          );
        },
      ),
    );
  }

  void _showDetail(BuildContext context, ModelInfo model) {
    final LocalLmModelMeta meta = model.meta;
    showDialog<void>(
      context: context,
      builder: (BuildContext context) {
        final ThemeData theme = Theme.of(context);
        return AlertDialog(
          title: Text(model.id, style: theme.textTheme.titleMedium),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              _DetailRow(label: '端口', value: model.port?.toString() ?? '—'),
              _DetailRow(
                  label: '后端',
                  value: meta.backend.isEmpty ? 'cpu' : meta.backend),
              _DetailRow(
                  label: '上下文', value: meta.ctx == 0 ? '—' : '${meta.ctx}'),
              _DetailRow(
                  label: '量化', value: meta.quant.isEmpty ? '—' : meta.quant),
              _DetailRow(
                  label: '参数量', value: meta.params.isEmpty ? '—' : meta.params),
              _DetailRow(
                  label: '体积', value: meta.size.isEmpty ? '—' : meta.size),
              _DetailRow(label: '视觉', value: meta.vision ? '支持' : '不支持'),
              _DetailRow(label: '思考', value: meta.reasoning ? '支持' : '不支持'),
              _DetailRow(
                label: '可训练',
                value: meta.trainable ? 'F32，可直接微调' : '量化权重，仅推理',
              ),
              _DetailRow(
                label: '联网检索',
                value: meta.webSearchModes.isEmpty
                    ? '—'
                    : meta.webSearchModes.join(' / '),
              ),
            ],
          ),
          actions: <Widget>[
            TextButton(
              onPressed: () => Navigator.of(context).pop(),
              child: const Text('关闭'),
            ),
          ],
        );
      },
    );
  }
}

class _ModelCard extends StatelessWidget {
  const _ModelCard({required this.model, required this.onTap});

  final ModelInfo model;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    final LocalLmModelMeta meta = model.meta;

    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(LocalLmRadius.md),
      child: Container(
        padding: const EdgeInsets.all(LocalLmSpace.md),
        decoration: BoxDecoration(
          color: theme.colorScheme.surfaceContainer,
          borderRadius: BorderRadius.circular(LocalLmRadius.md),
          border: Border.all(color: theme.colorScheme.outline),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                Expanded(
                  child: Text(
                    model.id,
                    style: theme.textTheme.titleMedium,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
                const SizedBox(width: LocalLmSpace.sm),
                Text(
                  model.portLabel,
                  style: LocalLmType.mono(
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            ),
            if (meta.summary.isNotEmpty) ...<Widget>[
              const SizedBox(height: LocalLmSpace.xs),
              Text(
                meta.summary,
                style: LocalLmType.mono(
                  color: theme.colorScheme.onSurfaceVariant,
                ),
              ),
            ],
            const SizedBox(height: LocalLmSpace.sm),
            Wrap(
              spacing: LocalLmSpace.sm,
              runSpacing: LocalLmSpace.xs,
              children: <Widget>[
                if (meta.vision) _Tag(label: '视觉', color: status.info),
                if (meta.reasoning) _Tag(label: '思考', color: status.warning),
                if (meta.trainable)
                  _Tag(label: '可训练', color: status.success)
                else
                  _Tag(
                    label: '仅推理',
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                if (meta.gpu)
                  _Tag(
                    label: meta.backend.isEmpty
                        ? 'GPU'
                        : meta.backend.toUpperCase(),
                    color: status.success,
                  ),
                _Tag(
                  label: 'ctx ${meta.ctx}',
                  color: theme.colorScheme.onSurfaceVariant,
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _Tag extends StatelessWidget {
  const _Tag({required this.label, required this.color});

  final String label;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(
        horizontal: LocalLmSpace.sm,
        vertical: 2,
      ),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(LocalLmRadius.sm),
        border: Border.all(color: color.withOpacity(0.5)),
      ),
      child: Text(
        label,
        style: LocalLmType.mono(color: color).copyWith(fontSize: 11),
      ),
    );
  }
}

class _DetailRow extends StatelessWidget {
  const _DetailRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 2),
      child: Row(
        children: <Widget>[
          SizedBox(
            width: 72,
            child: Text(
              label,
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: LocalLmType.mono(
                color: theme.colorScheme.onSurface,
                fontSize: 12,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _EmptyState extends StatelessWidget {
  const _EmptyState();

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 420),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            Text('还没有运行中的模型', style: theme.textTheme.titleMedium),
            const SizedBox(height: LocalLmSpace.sm),
            Text(
              '桌面或 Android 端去「服务」页添加并启动一个实例；\n'
              'iOS / 鸿蒙端检查服务地址与控制端是否已启动模型。',
              textAlign: TextAlign.center,
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _ErrorState extends StatelessWidget {
  const _ErrorState({required this.message, required this.onRetry});

  final String message;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final StatusColors status =
        theme.extension<StatusColors>() ?? StatusColors.dark;
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 420),
        child: Padding(
          padding: const EdgeInsets.all(LocalLmSpace.xl),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: <Widget>[
              Icon(Icons.cloud_off_outlined, color: status.danger, size: 32),
              const SizedBox(height: LocalLmSpace.md),
              Text(
                message,
                textAlign: TextAlign.center,
                style: theme.textTheme.bodyMedium,
              ),
              const SizedBox(height: LocalLmSpace.lg),
              FilledButton(
                onPressed: onRetry,
                child: const Text('重试'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
