import 'package:flutter/material.dart';

import '../../../app/widgets/skeleton_notice.dart';

/// 模型页。P3 落地：下载、删除、磁盘占用、能力标签。
class ModelsPage extends StatelessWidget {
  const ModelsPage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('模型')),
      body: const SkeletonNotice(
        title: '模型页（骨架）',
        items: <String>[
          'P3：本地模型列表与下载队列（GGUF / mmproj / whisper）',
          'P3：模型卡片展示等宽元数据（量化 · 参数量 · 体积）与能力标签',
          'P2：远端模式下只读展示 GET /v1/models 的结果',
        ],
        footnote: '元数据字段见 docs/接口设计-api-design-principles.md 4.2 节。',
      ),
    );
  }
}
