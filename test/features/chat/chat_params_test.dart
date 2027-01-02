import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/features/chat/domain/chat_params.dart';

void main() {
  group('ChatParams.toJson', () {
    test('默认值直接可用', () {
      final Map<String, dynamic> body =
          const ChatParams().toJson(model: 'local');
      expect(body['model'], 'local');
      expect(body['stream'], isTrue);
      expect(body['temperature'], 0.7);
      expect(body['max_tokens'], 768);
      expect(body['reasoning_format'], 'deepseek');
      expect(
        (body['chat_template_kwargs']
            as Map<String, dynamic>)['enable_thinking'],
        isTrue,
      );
      expect(body.containsKey('web_search'), isFalse);
    });

    test('关思考时下发 none 并关闭模板开关', () {
      final Map<String, dynamic> body =
          const ChatParams(enableThinking: false).toJson();
      expect(body['reasoning_format'], 'none');
      expect(
        (body['chat_template_kwargs']
            as Map<String, dynamic>)['enable_thinking'],
        isFalse,
      );
    });

    test('联网检索参数只在打开时出现，且越界自动收回', () {
      final Map<String, dynamic> body = const ChatParams(
        webSearch: true,
        webSearchMode: WebSearchMode.think,
        webSearchRounds: 99,
        webSearchResults: 0,
      ).toJson();
      expect(body['web_search'], isTrue);
      expect(body['web_search_mode'], 'think');
      expect(body['web_search_rounds'], 5);
      expect(body['web_search_results'], 1);
    });

    test('采样参数越界被夹到合法区间', () {
      final Map<String, dynamic> body = const ChatParams(
        temperature: 9,
        topP: -1,
        topK: 0,
        maxTokens: 0,
      ).toJson();
      expect(body['temperature'], 2.0);
      expect(body['top_p'], 0.0);
      expect(body['top_k'], 1);
      expect(body['max_tokens'], 1);
    });
  });
}
