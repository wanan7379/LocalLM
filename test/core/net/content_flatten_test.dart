import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/core/net/content_flatten.dart';

void main() {
  group('flattenContent', () {
    test('字符串原样返回', () {
      expect(flattenContent('你好'), '你好');
    });

    test('单层多模态数组：文本保留，图片用占位符', () {
      final String text = flattenContent(<dynamic>[
        <String, dynamic>{'type': 'text', 'text': '这张图里有什么'},
        <String, dynamic>{
          'type': 'image_url',
          'image_url': <String, dynamic>{'url': 'data:image/jpeg;base64,AAA'},
        },
      ]);
      expect(text, '这张图里有什么\n[图片]');
    });

    test('多层嵌套数组会被展开并去空行', () {
      final String text = flattenContent(<dynamic>[
        <dynamic>[
          <String, dynamic>{'type': 'text', 'text': '第一段'},
          <String, dynamic>{'text': ''},
        ],
        <dynamic>[
          <String, dynamic>{'type': 'input_audio'},
        ],
      ]);
      expect(text, '第一段\n[音频]');
    });

    test('未知类型回落到嵌套的 text/content', () {
      expect(
        flattenContent(<String, dynamic>{'type': 'weird', 'text': '兜底'}),
        '兜底',
      );
    });

    test('只有 tool_calls 的消息也能取到文本', () {
      final String text = messageText(<String, dynamic>{
        'role': 'assistant',
        'tool_calls': <dynamic>[
          <String, dynamic>{
            'function': <String, dynamic>{
              'name': 'get_weather',
              'arguments': '{"city":"上海"}',
            },
          },
        ],
      });
      expect(text, contains('get_weather'));
      expect(text, contains('上海'));
    });
  });

  group('lastUserText', () {
    test('取最后一条用户消息，忽略图片之外的助手消息', () {
      final String text = lastUserText(<Map<String, dynamic>>[
        <String, dynamic>{'role': 'user', 'content': '第一句'},
        <String, dynamic>{'role': 'assistant', 'content': '回答'},
        <String, dynamic>{
          'role': 'user',
          'content': <dynamic>[
            <String, dynamic>{'type': 'text', 'text': '第二句'},
          ],
        },
      ]);
      expect(text, '第二句');
    });

    test('没有用户消息时返回空串', () {
      expect(
        lastUserText(<Map<String, dynamic>>[
          <String, dynamic>{'role': 'assistant', 'content': '嗨'},
        ]),
        '',
      );
    });
  });
}
