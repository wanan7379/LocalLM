import 'package:flutter/foundation.dart';

import 'chat_message.dart';

/// 一个会话。字段与对照分支 `chat/ChatStore.kt` 的 `ChatSession` 对齐，
/// 方便把 `main` 的 `sessions.json` 直接读进来。
@immutable
class ChatSession {
  const ChatSession({
    required this.id,
    required this.title,
    required this.updatedAt,
    required this.messages,
  });

  final String id;
  final String title;
  final DateTime updatedAt;
  final List<ChatMessage> messages;

  ChatSession copyWith({
    String? title,
    DateTime? updatedAt,
    List<ChatMessage>? messages,
  }) {
    return ChatSession(
      id: id,
      title: title ?? this.title,
      updatedAt: updatedAt ?? this.updatedAt,
      messages: messages ?? this.messages,
    );
  }

  /// 标题取首条用户消息前 20 字，与对照分支一致。
  static String titleFrom(String text) {
    final String flat = text.replaceAll(RegExp(r'\s+'), ' ').trim();
    if (flat.isEmpty) {
      return '新会话';
    }
    return flat.length <= 20 ? flat : '${flat.substring(0, 20)}…';
  }
}
