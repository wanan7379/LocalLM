import 'package:flutter/material.dart';

import '../../../app/widgets/skeleton_notice.dart';

/// 对话页。P1 落地：会话列表、流式渲染、思考折叠块、图片/语音输入。
class ChatPage extends StatelessWidget {
  const ChatPage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('对话')),
      body: const SkeletonNotice(
        title: '对话页（骨架）',
        items: <String>[
          'P1：会话持久化、Markdown 渲染、增量正文 + 折叠思考块',
          'P1：模型选择器读 /v1/models，按能力位决定图片/思考入口',
          'P1：停止生成、失败重试、断流容错（只认 delta.content）',
          'P3：图片、录音转写、链接抓取作为附加上下文',
        ],
        footnote: '协议约束见 docs/接口设计-api-design-principles.md 4.5 节。',
      ),
    );
  }
}
