import 'package:dio/dio.dart';

import '../config/app_config.dart';
import 'api_error.dart';
import 'api_types.dart';

/// 指向聚合网关的统一客户端。
///
/// P1 会在这里补 `streamChat`（返回 `Stream<SseEvent>`）；骨架期先把
/// 地址归一化、鉴权、错误映射这三件容易各端写歪的事定下来。
class LocalLmApi {
  LocalLmApi({required String baseUrl, String apiKey = '', Dio? dio})
      : baseUrl = normalizeBaseUrl(baseUrl),
        _apiKey = apiKey,
        _dio = dio ?? Dio();

  final String baseUrl;
  final String _apiKey;
  final Dio _dio;

  /// 归一化用户输入：补协议、去尾斜杠、把 `/v1/...` 截成根地址。
  /// 允许用户直接粘 `http://ip:8080/v1/chat/completions`。
  static String normalizeBaseUrl(String raw) {
    String value = raw.trim();
    if (value.isEmpty) {
      return AppConfig.defaultBaseUrl;
    }
    if (!value.startsWith('http://') && !value.startsWith('https://')) {
      value = 'http://$value';
    }
    while (value.endsWith('/')) {
      value = value.substring(0, value.length - 1);
    }
    final int marker = value.indexOf('/v1');
    if (marker >= 0) {
      value = value.substring(0, marker);
    }
    return value;
  }

  Map<String, String> get _headers => <String, String>{
        'Accept': 'application/json',
        if (_apiKey.isNotEmpty) 'Authorization': 'Bearer $_apiKey',
      };

  /// `GET /health`：免鉴权的轻量探活，用于「测试连接」。
  Future<bool> health() async {
    try {
      final Response<dynamic> response = await _dio.get<dynamic>(
        '$baseUrl/health',
        options: Options(
          headers: _headers,
          receiveTimeout: AppConfig.connectTimeout,
          validateStatus: (int? status) => status != null && status < 500,
        ),
      );
      return response.statusCode == 200;
    } on DioException catch (error) {
      throw ApiException.fromDio(error);
    }
  }

  /// `GET /v1/models`：拿运行中实例的模型与能力元数据。
  Future<List<ModelInfo>> fetchModels() async {
    try {
      final Response<dynamic> response = await _dio.get<dynamic>(
        '$baseUrl/v1/models',
        options: Options(headers: _headers),
      );
      final Object? body = response.data;
      if (body is! Map<String, dynamic>) {
        throw ApiException.fromResponse(response.statusCode, body);
      }
      final Object? data = body['data'];
      if (data is! List<dynamic>) {
        return const <ModelInfo>[];
      }
      return data
          .whereType<Map<String, dynamic>>()
          .map(ModelInfo.fromJson)
          .toList(growable: false);
    } on DioException catch (error) {
      throw ApiException.fromDio(error);
    }
  }
}
