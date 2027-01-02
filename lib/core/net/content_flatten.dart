/// content 拍平规则，移植自对照分支 `engine/PromptContent.kt`。
///
/// OpenAI 的 `content` 可以是字符串、单层多模态数组，甚至是多层嵌套数组；
/// 这里统一拍成文本，图片/音频/文件用占位符表示（用于日志与检索问句，不用于渲染）。
const int _maxDepth = 6;

String flattenContent(Object? value) => _flatten(value, 0);

/// 一条消息的文本；只有 `tool_calls` 的消息也拼出来。
String messageText(Map<String, dynamic>? message) {
  if (message == null) {
    return '';
  }
  final String content = flattenContent(message['content']);
  if (content.trim().isNotEmpty) {
    return content;
  }
  final Object? calls = message['tool_calls'];
  if (calls is! List<dynamic>) {
    return content;
  }
  return calls
      .whereType<Map<dynamic, dynamic>>()
      .map((Map<dynamic, dynamic> call) {
        final Object? fn = call['function'];
        if (fn is! Map<dynamic, dynamic>) {
          return '';
        }
        return '${fn['name'] ?? ''} ${fn['arguments'] ?? ''}';
      })
      .where((String line) => line.trim().isNotEmpty)
      .join('\n')
      .trim();
}

/// 最后一条用户消息的文本。
String lastUserText(List<Map<String, dynamic>> messages) {
  for (int i = messages.length - 1; i >= 0; i--) {
    final Map<String, dynamic> message = messages[i];
    if (message['role'] != 'user') {
      continue;
    }
    final String text = messageText(message);
    if (text.trim().isNotEmpty) {
      return text;
    }
  }
  return '';
}

String _flatten(Object? value, int depth) {
  if (value == null || depth > _maxDepth) {
    return '';
  }
  if (value is String) {
    return value;
  }
  if (value is List<dynamic>) {
    final List<String> parts = value
        .map((Object? item) => _flatten(item, depth + 1))
        .where((String part) => part.trim().isNotEmpty)
        .toList(growable: false);
    return parts.join('\n');
  }
  if (value is Map<dynamic, dynamic>) {
    return _part(value, depth);
  }
  return value.toString();
}

String _part(Map<dynamic, dynamic> obj, int depth) {
  final String type = (obj['type'] as String? ?? '').toLowerCase();
  switch (type) {
    case 'text':
    case 'input_text':
    case 'output_text':
      return obj['text'] as String? ?? '';
    case 'image_url':
    case 'image':
    case 'input_image':
      return '[图片]';
    case 'input_audio':
    case 'audio':
      return '[音频]';
    case 'file':
    case 'input_file':
      return '[文件]';
    default:
      final Object? nested = obj['text'] ?? obj['content'];
      return nested == null ? '' : _flatten(nested, depth + 1);
  }
}
