import 'package:flutter/material.dart';

import '../../../app/widgets/skeleton_notice.dart';
import '../../../core/platform/capabilities.dart';

/// 服务页。P2 落地：实例管理 + 统一入口网关 + 链路日志。
class ServerPage extends StatelessWidget {
  const ServerPage({super.key});

  @override
  Widget build(BuildContext context) {
    final PlatformCapabilities caps = PlatformCapabilities.current();
    return Scaffold(
      appBar: AppBar(title: const Text('服务')),
      body: SkeletonNotice(
        title: '服务页（骨架）',
        items: <String>[
          'P2：实例卡片（端口、后端、状态），单停 / 全停',
          'P2：网关开关与端口，/v1/* 全套 + 统一错误体',
          'P2：链路日志表（来源 / 模型 / 状态 / 耗时）',
          if (!caps.localInference) '当前端（${caps.platform}）只做客户端，不提供本地实例与网关',
        ],
        footnote: '接口契约见 docs/接口设计-api-design-principles.md 第 4 节。',
      ),
    );
  }
}
