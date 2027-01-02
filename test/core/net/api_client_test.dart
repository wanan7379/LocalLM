import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/core/net/api_client.dart';

void main() {
  group('normalizeBaseUrl', () {
    test('补协议、去尾斜杠', () {
      expect(
        LocalLmApi.normalizeBaseUrl('192.168.1.23:8080/'),
        'http://192.168.1.23:8080',
      );
    });

    test('带 /v1 的地址归一化到根', () {
      expect(
        LocalLmApi.normalizeBaseUrl('http://127.0.0.1:8080/v1/'),
        'http://127.0.0.1:8080',
      );
    });

    test('误粘完整接口路径也能识别', () {
      expect(
        LocalLmApi.normalizeBaseUrl(
            'https://x.trycloudflare.com/v1/chat/completions'),
        'https://x.trycloudflare.com',
      );
    });

    test('空值回落默认地址', () {
      expect(LocalLmApi.normalizeBaseUrl('  '), 'http://127.0.0.1:8080/v1');
    });
  });
}
