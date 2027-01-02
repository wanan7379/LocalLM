import 'package:flutter/material.dart';

/// 颜色令牌。数值对应 `docs/UI规范-ui-ux-pro-max.md` 2.1 节，改这里也要改文档。
abstract final class LocalLmColors {
  /// 品牌种子色：青绿，代表「本地 / 在跑」。
  static const Color seed = Color(0xFF2E9E8F);

  static ColorScheme darkScheme() {
    final ColorScheme base = ColorScheme.fromSeed(
      seedColor: seed,
      brightness: Brightness.dark,
    );
    return base.copyWith(
      primary: const Color(0xFF4FD1BE),
      onPrimary: const Color(0xFF04211D),
      secondary: const Color(0xFF9AA7B4),
      surface: const Color(0xFF0F1214),
      onSurface: const Color(0xFFE6EBED),
      onSurfaceVariant: const Color(0xFF93A0A8),
      surfaceContainerLowest: const Color(0xFF0B0E10),
      surfaceContainerLow: const Color(0xFF121619),
      surfaceContainer: const Color(0xFF161A1D),
      surfaceContainerHigh: const Color(0xFF1D2226),
      surfaceContainerHighest: const Color(0xFF252C30),
      outline: const Color(0xFF2C3439),
      outlineVariant: const Color(0xFF232A2E),
      error: const Color(0xFFF2707A),
      onError: const Color(0xFF2A0509),
    );
  }

  static ColorScheme lightScheme() {
    final ColorScheme base = ColorScheme.fromSeed(
      seedColor: seed,
      brightness: Brightness.light,
    );
    return base.copyWith(
      primary: const Color(0xFF0E7C6F),
      onPrimary: const Color(0xFFFFFFFF),
      secondary: const Color(0xFF4B5966),
      surface: const Color(0xFFFBFCFC),
      onSurface: const Color(0xFF14191B),
      onSurfaceVariant: const Color(0xFF5A666D),
      surfaceContainerLowest: const Color(0xFFFFFFFF),
      surfaceContainerLow: const Color(0xFFF7F9F9),
      surfaceContainer: const Color(0xFFF2F4F4),
      surfaceContainerHigh: const Color(0xFFE9ECEC),
      surfaceContainerHighest: const Color(0xFFDFE4E4),
      outline: const Color(0xFFD3D9D9),
      outlineVariant: const Color(0xFFE3E8E8),
      error: const Color(0xFFC0392B),
      onError: const Color(0xFFFFFFFF),
    );
  }
}

/// 状态色。Material 的 [ColorScheme] 没有「运行中 / 思考中 / 元数据」这几个语义，
/// 用 [ThemeExtension] 承载，页面里通过 `Theme.of(context).extension<StatusColors>()` 取。
@immutable
class StatusColors extends ThemeExtension<StatusColors> {
  const StatusColors({
    required this.success,
    required this.warning,
    required this.info,
    required this.danger,
  });

  /// 实例运行中、连接成功。
  final Color success;

  /// 思考块、联网检索、降级提示。
  final Color warning;

  /// 模型元数据标签。
  final Color info;

  /// 失败、密钥错误（与 [ColorScheme.error] 同值，单独留出语义）。
  final Color danger;

  static const StatusColors dark = StatusColors(
    success: Color(0xFF57D9A3),
    warning: Color(0xFFE8B45C),
    info: Color(0xFF6FA8F5),
    danger: Color(0xFFF2707A),
  );

  static const StatusColors light = StatusColors(
    success: Color(0xFF0F8A5F),
    warning: Color(0xFFA9700F),
    info: Color(0xFF2D6FBF),
    danger: Color(0xFFC0392B),
  );

  @override
  StatusColors copyWith({
    Color? success,
    Color? warning,
    Color? info,
    Color? danger,
  }) {
    return StatusColors(
      success: success ?? this.success,
      warning: warning ?? this.warning,
      info: info ?? this.info,
      danger: danger ?? this.danger,
    );
  }

  @override
  StatusColors lerp(ThemeExtension<StatusColors>? other, double t) {
    if (other is! StatusColors) {
      return this;
    }
    return StatusColors(
      success: Color.lerp(success, other.success, t) ?? success,
      warning: Color.lerp(warning, other.warning, t) ?? warning,
      info: Color.lerp(info, other.info, t) ?? info,
      danger: Color.lerp(danger, other.danger, t) ?? danger,
    );
  }
}
