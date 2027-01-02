import 'package:flutter/foundation.dart';

enum ChatRole { system, user, assistant, tool }

/// 一条消息。思考内容单独存，渲染时不混入正文。
@immutable
class ChatMessage {
  const ChatMessage({
    required this.role,
    required this.content,
    this.reasoning = '',
    this.images = const <String>[],
    this.isStreaming = false,
  });

  final ChatRole role;
  final String content;

  /// `reasoning_content`（或正文里拆出来的 ` thinking…`）。
  final String reasoning;

  /// 图片（base64 或本地路径）。P1 只做透传与展示占位。
  final List<String> images;
  final bool isStreaming;

  ChatMessage copyWith({
    String? content,
    String? reasoning,
    List<String>? images,
    bool? isStreaming,
  }) {
    return ChatMessage(
      role: role,
      content: content ?? this.content,
      reasoning: reasoning ?? this.reasoning,
      images: images ?? this.images,
      isStreaming: isStreaming ?? this.isStreaming,
    );
  }

  /// 发请求时只带 role 与 content，思考内容不回传。
  Map<String, dynamic> toWire() {
    return <String, dynamic>{'role': role.name, 'content': content};
  }
}
