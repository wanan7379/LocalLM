import 'package:flutter/material.dart';

/// 字体令牌。对应 `docs/UI规范-ui-ux-pro-max.md` 2.2 节。
///
/// 规则：正文用系统无衬线，凡是「机器事实」（端口、量化、体积、耗时、日志、代码）
/// 一律走 [mono]，这是整套设计唯一的强特征。
abstract final class LocalLmType {
  /// 等宽字体回退链，与各端自带字体对齐。
  static const List<String> monoFamilyFallback = <String>[
    'JetBrains Mono',
    'Menlo',
    'Consolas',
    'DejaVu Sans Mono',
    'monospace',
  ];

  static TextTheme textTheme(TextTheme base) {
    return base.copyWith(
      headlineSmall: base.headlineSmall?.copyWith(
        fontSize: 20,
        height: 1.4,
        fontWeight: FontWeight.w600,
      ),
      titleMedium: base.titleMedium?.copyWith(
        fontSize: 16,
        height: 1.5,
        fontWeight: FontWeight.w600,
      ),
      bodyMedium: base.bodyMedium?.copyWith(fontSize: 14, height: 1.57),
      bodySmall: base.bodySmall?.copyWith(fontSize: 12, height: 1.5),
      labelMedium: base.labelMedium?.copyWith(fontSize: 12, height: 1.5),
      labelSmall: base.labelSmall?.copyWith(fontSize: 12, height: 1.5),
    );
  }

  /// 机器事实专用样式。
  static TextStyle mono({
    double fontSize = 12,
    Color? color,
    FontWeight weight = FontWeight.w400,
  }) {
    return TextStyle(
      fontFamily: monoFamilyFallback.first,
      fontFamilyFallback: monoFamilyFallback.sublist(1),
      fontSize: fontSize,
      height: 1.5,
      color: color,
      fontWeight: weight,
    );
  }
}
