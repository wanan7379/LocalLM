import 'package:flutter/material.dart';

import 'colors.dart';
import 'dimens.dart';
import 'typography.dart';

/// 主题装配。页面里取颜色用 `Theme.of(context).colorScheme`，
/// 取状态色用 `Theme.of(context).extension<StatusColors>()`，不要硬编码色值。
abstract final class LocalLmTheme {
  static ThemeData get dark => _build(Brightness.dark);

  static ThemeData get light => _build(Brightness.light);

  static ThemeData _build(Brightness brightness) {
    final bool isDark = brightness == Brightness.dark;
    final ColorScheme scheme = isDark
        ? LocalLmColors.darkScheme()
        : LocalLmColors.lightScheme();

    final ThemeData base = ThemeData(
      useMaterial3: true,
      brightness: brightness,
      colorScheme: scheme,
    );

    return base.copyWith(
      scaffoldBackgroundColor: scheme.surface,
      textTheme: LocalLmType.textTheme(base.textTheme),
      // 描边优先、不用阴影：卡片与分隔线都靠 outline 表达层级。
      dividerTheme: DividerThemeData(
        color: scheme.outlineVariant,
        thickness: 1,
        space: 1,
      ),
      extensions: <ThemeExtension<dynamic>>[
        isDark ? StatusColors.dark : StatusColors.light,
      ],
      materialTapTargetSize: MaterialTapTargetSize.padded,
      visualDensity: VisualDensity.standard,
    );
  }

  /// 卡片统一外观：1px 描边 + 容器色，无阴影。
  static BoxDecoration panelDecoration(ColorScheme scheme) {
    return BoxDecoration(
      color: scheme.surfaceContainer,
      borderRadius: BorderRadius.circular(LocalLmRadius.md),
      border: Border.all(color: scheme.outline),
    );
  }
}
