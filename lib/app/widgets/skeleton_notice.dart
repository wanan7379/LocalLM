import 'package:flutter/material.dart';

import '../theme/dimens.dart';

/// 骨架期的占位内容：写清「这页将来放什么」，不用假数据假装已完成。
class SkeletonNotice extends StatelessWidget {
  const SkeletonNotice({
    super.key,
    required this.title,
    required this.items,
    this.footnote,
  });

  final String title;
  final List<String> items;
  final String? footnote;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return SingleChildScrollView(
      padding: const EdgeInsets.all(LocalLmSpace.xl),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 560),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(title, style: theme.textTheme.headlineSmall),
              const SizedBox(height: LocalLmSpace.md),
              for (final String item in items)
                Padding(
                  padding: const EdgeInsets.only(bottom: LocalLmSpace.sm),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      Text(
                        '—',
                        style: theme.textTheme.bodyMedium?.copyWith(
                          color: theme.colorScheme.onSurfaceVariant,
                        ),
                      ),
                      const SizedBox(width: LocalLmSpace.sm),
                      Expanded(
                        child: Text(item, style: theme.textTheme.bodyMedium),
                      ),
                    ],
                  ),
                ),
              if (footnote != null) ...<Widget>[
                const SizedBox(height: LocalLmSpace.lg),
                Text(
                  footnote!,
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
