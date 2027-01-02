/// 全局常量。对应 `docs/接口设计-api-design-principles.md` 第 5 节的超时策略。
abstract final class AppConfig {
  static const String appName = 'LocalLM';
  static const String version = '1.0.0';

  /// 默认连本机网关（桌面 / Android 起服务后就是这个地址）。
  static const String defaultBaseUrl = 'http://127.0.0.1:8080/v1';

  static const Duration connectTimeout = Duration(seconds: 30);
  static const Duration receiveTimeout = Duration(seconds: 120);

  /// 流式：首包与片间允许的空闲时间。
  static const Duration streamIdleTimeout = Duration(seconds: 60);

  static const int defaultMaxTokens = 768;

  /// 本地环形日志容量，与服务端 `/v1/logs` 保持一致。
  static const int logCapacity = 200;
}
