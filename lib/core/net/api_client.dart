import 'dart:convert';

import 'package:dio/dio.dart';

import '../config/app_config.dart';
import '../log/ring_log.dart';
import 'api_error.dart';
import 'api_types.dart';
import 'sse.dart';

/// 指向聚合网关的统一客户端。
///
/// 负责三件容易各端写歪的事：地址归一化、鉴权、错误映射；
/// 另外把每次请求记进 [RingLog]，供「链路日志」页与本地记录对照。
class LocalLmApi {
  LocalLmApi({
    required String baseUrl,
    String apiKey = '',
    Dio? dio,
    RingLog? log,
  })  : baseUrl = normalizeBaseUrl(baseUrl),
        _apiKey = apiKey,
        _dio = dio ?? Dio(),
        _log = log;

  final String baseUrl;
  final String _apiKey;
  final Dio _dio;
  final RingLog? _log;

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
    final int started = DateTime.now().millisecondsSinceEpoch;
    try {
      final Response<dynamic> response = await _dio.get<dynamic>(
        '$baseUrl/health',
        options: Options(
          headers: _headers,
          receiveTimeout: AppConfig.connectTimeout,
          validateStatus: (int? status) => status != null && status < 500,
        ),
      );
      _record('GET', '/health', response.statusCode ?? 0, started);
      return response.statusCode == 200;
    } on DioException catch (error) {
      _record('GET', '/health', error.response?.statusCode ?? 0, started);
      throw ApiException.fromDio(error);
    }
  }

  /// `GET /v1/models`：拿运行中实例的模型与能力元数据。
  Future<List<ModelInfo>> fetchModels() async {
    final int started = DateTime.now().millisecondsSinceEpoch;
    try {
      final Response<dynamic> response = await _dio.get<dynamic>(
        '$baseUrl/v1/models',
        options: Options(headers: _headers),
      );
      _record('GET', '/v1/models', response.statusCode ?? 0, started);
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
      _record('GET', '/v1/models', error.response?.statusCode ?? 0, started);
      throw ApiException.fromDio(error);
    }
  }

  /// `GET /v1/logs`：服务端最近若干条链路日志。服务端不支持时抛 [ApiException]。
  Future<List<RequestLogEntry>> fetchLogs({int limit = 50}) async {
    final int started = DateTime.now().millisecondsSinceEpoch;
    try {
      final Response<dynamic> response = await _dio.get<dynamic>(
        '$baseUrl/v1/logs',
        queryParameters: <String, dynamic>{'limit': limit},
        options: Options(headers: _headers),
      );
      _record('GET', '/v1/logs', response.statusCode ?? 0, started);
      final Object? body = response.data;
      if (body is! Map<String, dynamic>) {
        return const <RequestLogEntry>[];
      }
      final Object? data = body['data'];
      if (data is! List<dynamic>) {
        return const <RequestLogEntry>[];
      }
      return data
          .whereType<Map<String, dynamic>>()
          .map(RequestLogEntry.fromJson)
          .toList(growable: false);
    } on DioException catch (error) {
      _record('GET', '/v1/logs', error.response?.statusCode ?? 0, started);
      throw ApiException.fromDio(error);
    }
  }

  /// `POST /v1/chat/completions`，`stream=true`。
  ///
  /// 只负责把字节流转成 [SseEvent]，业务字段的解析在 `ChatChunk`；
  /// 停止生成用 [cancelToken] 取消，已收到的内容由调用方保留。
  Stream<SseEvent> streamChat({
    required Map<String, dynamic> body,
    CancelToken? cancelToken,
  }) async* {
    final int started = DateTime.now().millisecondsSinceEpoch;
    int status = 0;
    final SseParser parser = SseParser();
    try {
      final Response<ResponseBody> response = await _dio.post<ResponseBody>(
        '$baseUrl/v1/chat/completions',
        data: body,
        cancelToken: cancelToken,
        options: Options(
          headers: <String, String>{
            ..._headers,
            'Accept': 'text/event-stream',
            'Content-Type': 'application/json',
          },
          responseType: ResponseType.stream,
          receiveTimeout: AppConfig.streamIdleTimeout,
        ),
      );
      status = response.statusCode ?? 0;
      final ResponseBody? payload = response.data;
      if (payload == null) {
        throw const ApiException(message: '服务没有返回内容');
      }
      await for (final String chunk in utf8.decoder.bind(payload.stream)) {
        for (final SseEvent event in parser.add(chunk)) {
          yield event;
        }
      }
      final SseEvent? tail = parser.flush();
      if (tail != null) {
        yield tail;
      }
    } on DioException catch (error) {
      status = error.response?.statusCode ?? status;
      throw await _streamError(error);
    } finally {
      _record('POST', '/v1/chat/completions', status, started);
    }
  }

  /// 流式请求的错误体在 `ResponseBody` 里，需要读出来才能拿到 `error.message`。
  Future<ApiException> _streamError(DioException error) async {
    final Response<dynamic>? response = error.response;
    if (response == null) {
      return ApiException.fromDio(error);
    }
    final Object? data = response.data;
    if (data is ResponseBody) {
      try {
        final String text = await utf8.decoder.bind(data.stream).join();
        return ApiException.fromResponse(response.statusCode, jsonDecode(text));
      } on Object {
        return ApiException.fromResponse(response.statusCode, null);
      }
    }
    return ApiException.fromResponse(response.statusCode, data);
  }

  void _record(String method, String path, int status, int startedMillis) {
    final RingLog? log = _log;
    if (log == null) {
      return;
    }
    final int ms = DateTime.now().millisecondsSinceEpoch - startedMillis;
    log.add(
      status >= 400 || status == 0 ? LogLevel.warn : LogLevel.info,
      '$method $path → $status · ${ms}ms',
    );
  }
}
