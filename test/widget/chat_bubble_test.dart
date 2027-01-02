import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/features/chat/domain/chat_message.dart';
import 'package:locallm/features/chat/presentation/widgets/chat_bubble.dart';

Widget _wrap(Widget child) {
  return MaterialApp(home: Scaffold(body: SingleChildScrollView(child: child)));
}

void main() {
  testWidgets('助手气泡渲染 Markdown，思考块默认折叠可展开', (WidgetTester tester) async {
    await tester.pumpWidget(
      _wrap(
        const ChatBubble(
          message: ChatMessage(
            role: ChatRole.assistant,
            content: '# 标题\n\n正文 **加粗**',
            reasoning: '先想一想',
          ),
        ),
      ),
    );

    expect(find.text('思考 · 4 字'), findsOneWidget);
    expect(find.text('先想一想'), findsNothing);

    await tester.tap(find.text('思考 · 4 字'));
    await tester.pump();
    expect(find.text('先想一想'), findsOneWidget);
  });

  testWidgets('用户消息右对齐展示原文', (WidgetTester tester) async {
    await tester.pumpWidget(
      _wrap(
        const ChatBubble(
          message: ChatMessage(role: ChatRole.user, content: '你好'),
        ),
      ),
    );
    expect(find.text('你好'), findsOneWidget);
  });
}
