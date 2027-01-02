/// 把正文里的思考标签拆到「思考通道」。
///
/// 对照分支的 `ThinkSplitter` 只认 `thinking` 字面量、结束标签为空串，
/// 实际效果是只剥词不分离；这里保留它的流式安全思路（半个标签留到下一片），
/// 把标签集合改成主流模型真实会吐的几种。
class ThinkSplitter {
  ThinkSplitter({required this.onText, required this.onReasoning});

  static const List<String> _openTags = <String>[
    '<think>',
    ' thinking',
    '<|think|>',
    '<｜begin▁of▁thinking｜>',
  ];
  static const List<String> _closeTags = <String>[
    '</think>',
    '<|/think|>',
    '<｜end▁of▁thinking｜>',
  ];

  final void Function(String) onText;
  final void Function(String) onReasoning;

  bool _inThink = false;
  String _buffer = '';

  void feed(String chunk) {
    _buffer += chunk;
    while (true) {
      if (!_inThink) {
        final _Hit? hit = _firstTag(_buffer, _openTags);
        if (hit == null) {
          _emitSafe(onText, _openTags);
          return;
        }
        if (hit.index > 0) {
          onText(_buffer.substring(0, hit.index));
        }
        _buffer = _buffer.substring(hit.index + hit.tag.length);
        _inThink = true;
      } else {
        final _Hit? hit = _firstTag(_buffer, _closeTags);
        if (hit == null) {
          _emitSafe(onReasoning, _closeTags);
          return;
        }
        if (hit.index > 0) {
          onReasoning(_buffer.substring(0, hit.index));
        }
        _buffer = _buffer.substring(hit.index + hit.tag.length);
        _inThink = false;
      }
    }
  }

  /// 流结束时把残留吐干净。
  void flush() {
    if (_buffer.isEmpty) {
      return;
    }
    if (_inThink) {
      onReasoning(_buffer);
    } else {
      onText(_buffer);
    }
    _buffer = '';
  }

  /// 只吐出「不可能再拼成标签」的部分，末端的半个标签留到下一片。
  void _emitSafe(void Function(String) sink, List<String> tags) {
    int keep = 0;
    final int maxKeep = _maxTagLength(tags) - 1;
    final int limit = _buffer.length < maxKeep ? _buffer.length : maxKeep;
    for (int k = limit; k >= 1; k--) {
      final String suffix = _buffer.substring(_buffer.length - k);
      if (tags.any((String tag) => tag.startsWith(suffix))) {
        keep = k;
        break;
      }
    }
    final int cut = _buffer.length - keep;
    if (cut > 0) {
      sink(_buffer.substring(0, cut));
      _buffer = _buffer.substring(cut);
    }
  }

  static int _maxTagLength(List<String> tags) {
    int max = 0;
    for (final String tag in tags) {
      if (tag.length > max) {
        max = tag.length;
      }
    }
    return max;
  }

  static _Hit? _firstTag(String text, List<String> tags) {
    _Hit? best;
    for (final String tag in tags) {
      final int index = text.indexOf(tag);
      if (index < 0) {
        continue;
      }
      if (best == null || index < best.index) {
        best = _Hit(index, tag);
      }
    }
    return best;
  }
}

class _Hit {
  const _Hit(this.index, this.tag);

  final int index;
  final String tag;
}
