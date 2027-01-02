import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/core/net/api_error.dart';

void main() {
  group('ApiException', () {
    test('解析标准错误体', () {
      final ApiException error =
          ApiException.fromResponse(404, const <String, dynamic>{
        'error': <String, dynamic>{
          'message': '模型 xxx 不存在，可用模型：yyy',
          'type': 'invalid_request_error',
          'code': 'model_not_found',
          'param': 'model',
        },
      });
      expect(error.code, 'model_not_found');
      expect(error.param, 'model');
      expect(error.friendly, contains('xxx'));
    });

    test('401 给出可执行的下一步而不是服务端原文', () {
      final ApiException error =
          ApiException.fromResponse(401, const <String, dynamic>{});
      expect(error.friendly, contains('API Key'));
    });

    test('503 提示去服务页启动实例', () {
      final ApiException error =
          ApiException.fromResponse(503, const <String, dynamic>{});
      expect(error.friendly, contains('没有实例'));
    });

    test('非 JSON 响应退化为 HTTP 状态码', () {
      final ApiException error = ApiException.fromResponse(502, '<html>');
      expect(error.message, 'HTTP 502');
    });

    test('空 responses 时给出兜底文案', () {
      const ApiException error = ApiException(message: '');
      expect(error.friendly, '请求失败');
    });
  });
}
