import 'package:flutter/material.dart' show Curve, Curves;

/// 尺寸令牌。对应 `docs/UI规范-ui-ux-pro-max.md` 2.3 节，4pt 栅格。
abstract final class LocalLmSpace {
  static const double xs = 4;
  static const double sm = 8;
  static const double md = 12;
  static const double lg = 16;
  static const double xl = 24;
}

abstract final class LocalLmRadius {
  static const double sm = 8;
  static const double md = 12;
  static const double lg = 16;
}

abstract final class LocalLmSize {
  /// 移动端可点区域下限。
  static const double minTapTarget = 44;

  /// 桌面端可点区域下限。
  static const double minTapTargetDesktop = 32;

  /// 正文最大宽度：超过这个宽度阅读会累。
  static const double readingMaxWidth = 720;

  /// 低于该宽度用底部导航，否则用侧栏。
  static const double railBreakpoint = 840;

  /// 三栏布局（侧栏 + 内容 + 详情）的断点。
  static const double threeColumnBreakpoint = 1280;

  /// 桌面窗口最小宽度。
  static const double minWindowWidth = 960;
}

abstract final class LocalLmMotion {
  static const Duration fast = Duration(milliseconds: 120);
  static const Duration normal = Duration(milliseconds: 200);
  static const Duration route = Duration(milliseconds: 240);

  /// 流式新内容插入。
  static const Duration streamIn = Duration(milliseconds: 160);

  static const Curve emphasized = Curves.easeOutCubic;

  /// 系统开启「减少动态效果」时统一归零。
  static Duration respect(bool reduceMotion, Duration value) {
    return reduceMotion ? Duration.zero : value;
  }
}
