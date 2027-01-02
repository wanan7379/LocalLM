import 'dart:convert';

import 'package:flutter/foundation.dart';

/// 一个 SSE 事件。OpenAI 兼容接口只用 `data`，`event` 留给非标准事件。
@immutable
class SseEvent {
  const SseEvent({this.event, required this.data});

  final String? event;
  final String data;

  /// `data: [DONE]` 是流的结束标记。
  bool get isDone => data.trim() == '[DONE]';

  /// 尽力解析成 JSON 对象；解析不出返回 null（心跳、纯文本片）。
  Map<String, dynamic>? get json {
    final String text = data.trim();
    if (text.isEmpty || text == '[DONE]') {
      return null;
    }
    try {
      final Object? decoded = jsonDecode(text);
      return decoded is Map<String, dynamic> ? decoded : null;
    } on FormatException {
      return null;
    }
  }

  @override
  String toString() => 'SseEvent(event: $event, data: $data)';
}

/// 增量 SSE 解析器。
///
/// 负责处理三类真机上一定会出现的边界：
/// 1. 分片切断行（一个 chunk 里只有半行）；
/// 2. `\r\n` 与 `\r` 换行；
/// 3. 注释行（`: keep-alive`）与多行 `data:`。
///
/// 契约见 `docs/接口设计-api-design-principles.md` 4.5 节。
class SseParser {
  final StringBuffer _buffer = StringBuffer();
  final List<String> _dataLines = <String>[];
  String? _eventName;

  /// 喂入一个原始分片，返回本次能完整解析出的事件（可能为空）。
  List<SseEvent> add(String chunk) {
    final List<SseEvent> events = <SseEvent>[];
    _buffer.write(chunk);
    String text = _buffer.toString();
    while (true) {
      final int index = text.indexOf('\n');
      if (index < 0) {
        break;
      }
      String line = text.substring(0, index);
      text = text.substring(index + 1);
      if (line.endsWith('\r')) {
        line = line.substring(0, line.length - 1);
      }
      final SseEvent? event = _handleLine(line);
      if (event != null) {
        events.add(event);
      }
    }
    _buffer
      ..clear()
      ..write(text);
    return events;
  }

  /// 上游没发空行就断流时，把残余数据作为最后一个事件吐出。
  SseEvent? flush() {
    if (_buffer.isNotEmpty) {
      String line = _buffer.toString();
      _buffer.clear();
      if (line.endsWith('\r')) {
        line = line.substring(0, line.length - 1);
      }
      _handleLine(line);
    }
    return _flush();
  }

  SseEvent? _handleLine(String line) {
    if (line.isEmpty) {
      return _flush();
    }
    if (line.startsWith(':')) {
      return null; // 注释 / 心跳
    }
    final int colon = line.indexOf(':');
    final String field = colon < 0 ? line : line.substring(0, colon);
    String value = colon < 0 ? '' : line.substring(colon + 1);
    if (value.startsWith(' ')) {
      value = value.substring(1);
    }
    switch (field) {
      case 'data':
        _dataLines.add(value);
        return null;
      case 'event':
        _eventName = value;
        return null;
      default:
        return null; // id / retry 等字段本项目不消费
    }
  }

  SseEvent? _flush() {
    if (_dataLines.isEmpty) {
      _eventName = null;
      return null;
    }
    final SseEvent event = SseEvent(
      event: _eventName,
      data: _dataLines.join('\n'),
    );
    _dataLines.clear();
    _eventName = null;
    return event;
  }
}
