import 'package:flutter/foundation.dart';

/// `GET /v1/models` 里的 `locallm.*` 能力元数据。
/// 字段含义见 `docs/接口设计-api-design-principles.md` 4.2 节；全部按可空/缺省处理。
@immutable
class LocalLmModelMeta {
  const LocalLmModelMeta({
    this.vision = false,
    this.gpu = false,
    this.backend = '',
    this.ctx = 0,
    this.quant = '',
    this.params = '',
    this.sizeBytes = 0,
    this.size = '',
    this.trainable = false,
    this.reasoning = false,
    this.webSearch = false,
    this.webSearchModes = const <String>[],
  });

  factory LocalLmModelMeta.fromJson(Map<String, dynamic> json) {
    return LocalLmModelMeta(
      vision: json['vision'] as bool? ?? false,
      gpu: json['gpu'] as bool? ?? false,
      backend: json['backend'] as String? ?? '',
      ctx: json['ctx'] as int? ?? 0,
      quant: json['quant'] as String? ?? '',
      params: json['params'] as String? ?? '',
      sizeBytes: json['size_bytes'] as int? ?? 0,
      size: json['size'] as String? ?? '',
      trainable: json['trainable'] as bool? ?? false,
      reasoning: json['reasoning'] as bool? ?? false,
      webSearch: json['web_search'] as bool? ?? false,
      webSearchModes: _stringList(json['web_search_modes']),
    );
  }

  final bool vision;
  final bool gpu;
  final String backend;
  final int ctx;
  final String quant;
  final String params;
  final int sizeBytes;
  final String size;
  final bool trainable;
  final bool reasoning;
  final bool webSearch;
  final List<String> webSearchModes;

  /// 模型卡片上的等宽元数据行：`Q4_K_M · 0.5B · 379 MB`，缺项自动省略。
  String get summary {
    final List<String> parts = <String>[
      if (quant.isNotEmpty) quant,
      if (params.isNotEmpty) params,
      if (size.isNotEmpty) size,
    ];
    return parts.join(' · ');
  }

  static List<String> _stringList(Object? raw) {
    if (raw is! List<dynamic>) {
      return const <String>[];
    }
    return raw.whereType<String>().toList(growable: false);
  }
}

/// `GET /v1/models` 的单个模型。
@immutable
class ModelInfo {
  const ModelInfo({
    required this.id,
    this.port,
    this.meta = const LocalLmModelMeta(),
  });

  factory ModelInfo.fromJson(Map<String, dynamic> json) {
    final Object? rawMeta = json['locallm'];
    return ModelInfo(
      id: json['id'] as String? ?? '',
      port: json['port'] as int?,
      meta: rawMeta is Map<String, dynamic>
          ? LocalLmModelMeta.fromJson(rawMeta)
          : const LocalLmModelMeta(),
    );
  }

  final String id;
  final int? port;
  final LocalLmModelMeta meta;

  /// 列表里没有端口时（纯客户端连远端）显示 id 就够。
  String get portLabel => port == null ? '' : ':$port';
}

/// `GET /v1/logs` 的一条链路日志。
@immutable
class RequestLogEntry {
  const RequestLogEntry({
    required this.time,
    required this.source,
    required this.method,
    required this.path,
    required this.model,
    required this.status,
    required this.ms,
  });

  factory RequestLogEntry.fromJson(Map<String, dynamic> json) {
    final int millis = json['time'] as int? ?? 0;
    return RequestLogEntry(
      time: DateTime.fromMillisecondsSinceEpoch(millis),
      source: json['source'] as String? ?? '',
      method: json['method'] as String? ?? '',
      path: json['path'] as String? ?? '',
      model: json['model'] as String? ?? '',
      status: json['status'] as int? ?? 0,
      ms: json['ms'] as int? ?? 0,
    );
  }

  final DateTime time;
  final String source;
  final String method;
  final String path;
  final String model;
  final int status;
  final int ms;

  bool get isError => status >= 400 || status == 0;
}
