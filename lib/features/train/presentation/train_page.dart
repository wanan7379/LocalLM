import 'package:flutter/material.dart';

import '../../../app/widgets/skeleton_notice.dart';
import '../../../core/platform/capabilities.dart';

/// 训练页。桌面 / Android 走本机流水线，iOS / 鸿蒙把参数下给服务端 `/v1/train`。
class TrainPage extends StatelessWidget {
  const TrainPage({super.key});

  @override
  Widget build(BuildContext context) {
    final PlatformCapabilities caps = PlatformCapabilities.current();
    return Scaffold(
      appBar: AppBar(title: const Text('训练')),
      body: SkeletonNotice(
        title: '训练页（骨架）',
        items: <String>[
          'P3：语料来源（本地文件 / 链接 / 粘贴）与切段清洗',
          'P3：参数（轮数、上下文、学习率、优化器、seed、线程、分块、每源段数）',
          if (caps.remoteTrainingOnly)
            '当前端（${caps.platform}）只做客户端：参数下给服务端 POST /v1/train，轮询进度'
          else
            '本机流水线：llama-quantize → llama-finetune → trained-*.gguf 进模型列表',
          'P3：进度、loss、日志尾巴、随时停止',
        ],
        footnote: '接口契约见 docs/接口设计-api-design-principles.md 4.8 节。',
      ),
    );
  }
}
