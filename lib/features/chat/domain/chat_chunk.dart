import 'package:flutter/foundation.dart';

import '../../../core/net/content_flatten.dart';
import '../../../core/net/sse.dart';

/// 一个流式分片里我们关心的字段。
///
/// 解析规则来自对照分支 `engine/ChatClient.kt`：
/// 只取 `choices[0].delta`（兼容 `message`）；思考字段有三个别名；
/// `content` 可能是数组，统一拍平；`finish_reason` 非空即结束。
@immutable
class ChatChunk {
  const ChatChunk({
    this.role,
    this.content = '',
    this.reasoning = '',
    this.finishReason,
  });

  /// 解析失败（心跳、`[DONE]`、没有 delta）返回 null。
  static ChatChunk? fromEvent(SseEvent event) {
    if (event.isDone) {
      return null;
    }
    final Map<String, dynamic>? json = event.json;
    if (json == null) {
      return null;
    }
    final Object? choices = json['choices'];
    if (choices is! List<dynamic> || choices.isEmpty) {
      return null;
    }
    final Object? first = choices.first;
    if (first is! Map<String, dynamic>) {
      return null;
    }
    final Object? rawDelta = first['delta'] ?? first['message'];
    if (rawDelta is! Map<String, dynamic>) {
      return null;
    }
    final Object? finish = first['finish_reason'];
    return ChatChunk(
      role: rawDelta['role'] as String?,
      content: flattenContent(rawDelta['content']),
      reasoning: _firstText(rawDelta, const <String>[
        'reasoning_content',
        'reasoning',
        'thinking',
      ]),
      finishReason: finish is String && finish.isNotEmpty ? finish : null,
    );
  }

  final String? role;
  final String content;
  final String reasoning;
  final String? finishReason;

  bool get isEmpty => content.isEmpty && reasoning.isEmpty;

  static String _firstText(Map<String, dynamic> obj, List<String> keys) {
    for (final String key in keys) {
      final String value = flattenContent(obj[key]);
      if (value.trim().isNotEmpty) {
        return value;
      }
    }
    return '';
  }
}
