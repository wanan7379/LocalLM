import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/core/net/sse.dart';
import 'package:locallm/features/chat/domain/chat_chunk.dart';

SseEvent _event(Object payload) => SseEvent(data: jsonEncode(payload));

void main() {
  group('ChatChunk.fromEvent', () {
    test('首包只有 role', () {
      final ChatChunk? chunk = ChatChunk.fromEvent(
        _event(<String, dynamic>{
          'choices': <dynamic>[
            <String, dynamic>{
              'delta': <String, dynamic>{'role': 'assistant'},
              'finish_reason': null,
            },
          ],
        }),
      );
      expect(chunk, isNotNull);
      expect(chunk!.role, 'assistant');
      expect(chunk.content, isEmpty);
      expect(chunk.finishReason, isNull);
    });

    test('增量内容与结束标识', () {
      final ChatChunk? chunk = ChatChunk.fromEvent(
        _event(<String, dynamic>{
          'choices': <dynamic>[
            <String, dynamic>{
              'delta': <String, dynamic>{'content': '你好'},
              'finish_reason': 'stop',
            },
          ],
        }),
      );
      expect(chunk!.content, '你好');
      expect(chunk.finishReason, 'stop');
    });

    test('content 是数组时拍平', () {
      final ChatChunk? chunk = ChatChunk.fromEvent(
        _event(<String, dynamic>{
          'choices': <dynamic>[
            <String, dynamic>{
              'delta': <String, dynamic>{
                'content': <dynamic>[
                  <String, dynamic>{'type': 'text', 'text': '两段'},
                  <String, dynamic>{'type': 'text', 'text': '文本'},
                ],
              },
            },
          ],
        }),
      );
      expect(chunk!.content, '两段\n文本');
    });

    test('思考字段三个别名都认', () {
      for (final String key in <String>[
        'reasoning_content',
        'reasoning',
        'thinking',
      ]) {
        final ChatChunk? chunk = ChatChunk.fromEvent(
          _event(<String, dynamic>{
            'choices': <dynamic>[
              <String, dynamic>{
                'delta': <String, dynamic>{key: '想一想'},
              },
            ],
          }),
        );
        expect(chunk!.reasoning, '想一想', reason: key);
      }
    });

    test('[DONE] 与无 delta 的分片返回 null', () {
      expect(ChatChunk.fromEvent(const SseEvent(data: '[DONE]')), isNull);
      expect(
        ChatChunk.fromEvent(_event(<String, dynamic>{'choices': <dynamic>[]})),
        isNull,
      );
    });
  });
}
