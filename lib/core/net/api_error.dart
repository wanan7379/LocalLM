import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';

/// 统一错误体。字段与 `docs/接口设计-api-design-principles.md` 3.2 节一致。
@immutable
class ApiException implements Exception {
  const ApiException({
    required this.message,
    this.statusCode,
    this.type,
    this.code,
    this.param,
  });

  /// 从响应体解析；解析不出结构时退化为「HTTP <code>」。
  factory ApiException.fromResponse(int? statusCode, Object? body) {
    if (body is Map<String, dynamic>) {
      final Object? rawError = body['error'];
      if (rawError is Map<String, dynamic>) {
        return ApiException(
          message: rawError['message'] as String? ?? '',
          statusCode: statusCode,
          type: rawError['type'] as String?,
          code: rawError['code'] as String?,
          param: rawError['param'] as String?,
        );
      }
      final Object? rawMessage = body['message'];
      if (rawMessage is String && rawMessage.isNotEmpty) {
        return ApiException(message: rawMessage, statusCode: statusCode);
      }
    }
    return ApiException(
      message: statusCode == null ? '请求失败' : 'HTTP $statusCode',
      statusCode: statusCode,
    );
  }

  factory ApiException.fromDio(DioException error) {
    final Response<dynamic>? response = error.response;
    if (response != null) {
      return ApiException.fromResponse(response.statusCode, response.data);
    }
    return ApiException(message: _networkMessage(error));
  }

  final String message;
  final int? statusCode;
  final String? type;
  final String? code;
  final String? param;

  /// 界面直接展示的文案：状态码优先给出「下一步做什么」，其余回落到服务端原文。
  String get friendly {
    final bool hasServerMessage =
        message.isNotEmpty && !message.startsWith('HTTP ');
    if (code == 'model_not_found' && hasServerMessage) {
      return message;
    }
    switch (statusCode) {
      case 400:
        return hasServerMessage ? message : '请求参数有误';
      case 401:
        return 'API Key 不对或没填，去「设置 → 连接」检查';
      case 404:
        return hasServerMessage ? message : '接口不存在，检查地址是否以 /v1 结尾';
      case 409:
        return hasServerMessage ? message : '有任务正在运行，先等待或停止';
      case 503:
        return hasServerMessage ? message : '没有实例在跑，去「服务」页启动一个';
      case 504:
        return '上游超时，稍后重试';
    }
    return hasServerMessage ? message : '请求失败';
  }

  static String _networkMessage(DioException error) {
    switch (error.type) {
      case DioExceptionType.connectionTimeout:
      case DioExceptionType.sendTimeout:
      case DioExceptionType.receiveTimeout:
      case DioExceptionType.transformTimeout:
        return '连接超时，检查地址与网络';
      case DioExceptionType.connectionError:
        return '连不上服务，确认地址、端口与「允许局域网访问」开关';
      case DioExceptionType.cancel:
        return '请求已取消';
      case DioExceptionType.badCertificate:
        return '证书校验失败';
      case DioExceptionType.badResponse:
        return '服务返回异常';
      case DioExceptionType.unknown:
        return error.message ?? '网络异常';
    }
  }

  @override
  String toString() => 'ApiException($statusCode, $code): $message';
}
