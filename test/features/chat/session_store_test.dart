import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/features/chat/data/session_store.dart';
import 'package:locallm/features/chat/domain/chat_message.dart';
import 'package:locallm/features/chat/domain/chat_session.dart';

void main() {
  group('sessions.json', () {
    test('编码再解码保持内容', () {
      final ChatSession session = ChatSession(
        id: 's1',
        title: '新会话',
        updatedAt: DateTime.fromMillisecondsSinceEpoch(1735689600000),
        messages: const <ChatMessage>[
          ChatMessage(role: ChatRole.user, content: '你好'),
          ChatMessage(
            role: ChatRole.assistant,
            content: '你好，有什么可以帮你',
            reasoning: '先打个招呼',
          ),
        ],
      );
      final List<ChatSession> back =
          decodeSessions(encodeSessions(<ChatSession>[session]));
      expect(back, hasLength(1));
      expect(back.single.id, 's1');
      expect(back.single.updatedAt.millisecondsSinceEpoch, 1735689600000);
      expect(back.single.messages, hasLength(2));
      expect(back.single.messages.last.reasoning, '先打个招呼');
    });

    test('读得懂对照分支的旧格式（含 images / audioUri）', () {
      const String raw = '''
[{"id":"old","title":"旧会话","updatedAt":1735689600000,
  "messages":[{"role":"user","content":"看图","reasoning":"",
    "images":["a.jpg"],"audioUri":null},
   {"role":"assistant","content":"好的"}]}]
''';
      final List<ChatSession> sessions = decodeSessions(raw);
      expect(sessions.single.id, 'old');
      expect(sessions.single.messages.first.images, <String>['a.jpg']);
      expect(sessions.single.messages.last.role, ChatRole.assistant);
    });

    test('坏数据不抛异常', () {
      expect(decodeSessions('不是 json'), isEmpty);
      expect(decodeSessions('{"a":1}'), isEmpty);
    });
  });

  group('ChatSession.titleFrom', () {
    test('取前 20 字并折叠空白', () {
      expect(ChatSession.titleFrom('  你好  世界 '), '你好 世界');
      expect(ChatSession.titleFrom(''), '新会话');
      expect(
        ChatSession.titleFrom('一' * 30).length,
        21, // 20 字 + 省略号
      );
    });
  });
}
