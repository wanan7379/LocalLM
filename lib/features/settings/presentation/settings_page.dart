import 'package:flutter/material.dart';

import '../../../app/widgets/skeleton_notice.dart';

/// 设置页。P1 落地：连接（BaseURL / API Key / 测试连接）、对话参数。
class SettingsPage extends StatelessWidget {
  const SettingsPage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('设置')),
      body: const SkeletonNotice(
        title: '设置页（骨架）',
        items: <String>[
          'P1：连接 —— BaseURL、API Key、「测试连接」调 GET /v1/models',
          'P1：对话参数 —— 采样、思考开关、思考时联网补充',
          'P3：语音与训练 —— 录音权限、训练器路径、远程训练默认参数',
          'P4：关于 —— 版本、开源许可、更新检查',
        ],
        footnote: '地址归一化规则见 lib/core/net/api_client.dart 的 normalizeBaseUrl。',
      ),
    );
  }
}
