import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/core/net/sse.dart';

void main() {
  group('SseParser', () {
    test('一个分片里含多行与结束标记', () {
      final SseParser parser = SseParser();
      final List<SseEvent> events = parser.add(
        'data: {"choices":[{"delta":{"role":"assistant"},"finish_reason":null}]}\n\n'
        'data: {"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}\n\n'
        'data: [DONE]\n\n',
      );
      expect(events, hasLength(3));
      expect(events.first.json?['choices'], isNotNull);
      expect(events.last.isDone, isTrue);
    });

    test('分片切断行时不会丢事件', () {
      final SseParser parser = SseParser();
      expect(parser.add('data: {"cho'), isEmpty);
      final List<SseEvent> events = parser.add('ices":[]}\n\n');
      expect(events, hasLength(1));
      expect(events.single.json?['choices'], isEmpty);
      expect(parser.add('data: [DONE]\n\n').single.isDone, isTrue);
    });

    test('CRLF 换行与注释、event 行都能处理', () {
      final SseParser parser = SseParser();
      final List<SseEvent> events = parser.add(
        ': keep-alive\r\n\r\nevent: message\r\ndata: {"a":1}\r\n\r\n',
      );
      expect(events, hasLength(1));
      expect(events.single.event, 'message');
      expect(events.single.json?['a'], 1);
    });

    test('多行 data 用换行拼接', () {
      final SseParser parser = SseParser();
      final List<SseEvent> events = parser.add('data: a\ndata: b\n\n');
      expect(events.single.data, 'a\nb');
      expect(events.single.json, isNull);
    });

    test('上游没发空行就断流时，flush 吐出残余事件', () {
      final SseParser parser = SseParser();
      expect(parser.add('data: [DONE]'), isEmpty);
      final SseEvent? tail = parser.flush();
      expect(tail, isNotNull);
      expect(tail!.isDone, isTrue);
    });
  });
}
