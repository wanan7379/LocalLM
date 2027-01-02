import 'dart:io' show Platform;

import 'package:flutter/foundation.dart';

/// 端能力分级。对应 `docs/Flutter迁移基线清单.md` 第 3 节的 A/B/C 规则。
@immutable
class PlatformCapabilities {
  const PlatformCapabilities({
    required this.platform,
    required this.localInference,
    required this.localTraining,
    required this.backgroundService,
    required this.tunnel,
    required this.voiceTranscription,
    required this.imageInput,
  });

  /// 当前端的能力，按 `Platform.operatingSystem` 判定。
  /// 鸿蒙（ohos）在上游 Flutter 里 `operatingSystem` 报 `ohos`，走客户端档位。
  factory PlatformCapabilities.current() {
    final String os = Platform.operatingSystem;
    final bool desktop =
        os == 'windows' || os == 'linux' || os == 'macos';
    final bool android = os == 'android';
    final bool ohos = os == 'ohos';
    final bool full = desktop || android;

    return PlatformCapabilities(
      platform: os,
      localInference: full,
      localTraining: full,
      backgroundService: desktop || android,
      tunnel: desktop || android,
      // 鸿蒙的录音容器暂不能转写（见基线清单 1.5 节），先按不可用处理。
      voiceTranscription: !ohos,
      imageInput: true,
    );
  }

  final String platform;

  /// 能否在本机跑 `llama-server`。
  final bool localInference;

  /// 能否在本机跑 `llama-finetune`。
  final bool localTraining;

  /// 桌面托盘 / Android 前台服务。
  final bool backgroundService;

  /// 能否拉起 cloudflared / EasyTier。
  final bool tunnel;

  /// 能否录音并转写。
  final bool voiceTranscription;

  /// 能否选图（相册 / 拍照）。
  final bool imageInput;

  /// 只做客户端的端（iOS / 鸿蒙）需要把训练参数下给服务端。
  bool get remoteTrainingOnly => !localTraining;
}
