import 'package:flutter_test/flutter_test.dart';
import 'package:locallm/features/chat/domain/think_splitter.dart';

void main() {
  group('ThinkSplitter', () {
    test('普通文本原样进正文', () {
      final StringBuffer text = StringBuffer();
      final StringBuffer reason = StringBuffer();
      ThinkSplitter(
        onText: text.write,
        onReasoning: reason.write,
      ).feed('普通回答');
      expect(text.toString(), '普通回答');
      expect(reason.toString(), isEmpty);
    });

    test('think 标签内的内容进思考，标签外进正文', () {
      final StringBuffer text = StringBuffer();
      final StringBuffer reason = StringBuffer();
      ThinkSplitter(onText: text.write, onReasoning: reason.write)
        ..feed('前言<think>先想一下</think>结论')
        ..flush();
      expect(reason.toString(), '先想一下');
      expect(text.toString(), '前言结论');
    });

    test('标签被分片切断时不丢字', () {
      final StringBuffer text = StringBuffer();
      final StringBuffer reason = StringBuffer();
      final ThinkSplitter splitter = ThinkSplitter(
        onText: text.write,
        onReasoning: reason.write,
      );
      splitter
        ..feed('答<thi')
        ..feed('nk>思')
        ..feed('考</thi')
        ..feed('nk>正文')
        ..flush();
      expect(reason.toString(), '思考');
      expect(text.toString(), '答正文');
    });

    test('流结束时未闭合的思考也吐出来', () {
      final StringBuffer text = StringBuffer();
      final StringBuffer reason = StringBuffer();
      ThinkSplitter(onText: text.write, onReasoning: reason.write)
        ..feed('开头 <think>还没想完')
        ..flush();
      expect(reason.toString(), '还没想完');
      expect(text.toString(), '开头 ');
    });

    test('DeepSeek 特殊 token 也能识别', () {
      final StringBuffer text = StringBuffer();
      final StringBuffer reason = StringBuffer();
      ThinkSplitter(onText: text.write, onReasoning: reason.write)
        ..feed('<｜begin▁of▁thinking｜>推理<｜end▁of▁thinking｜>答案')
        ..flush();
      expect(reason.toString(), '推理');
      expect(text.toString(), '答案');
    });
  });
}
