import 'package:flutter/foundation.dart';

import '../domain/chat_session.dart';

/// 对话页状态：会话列表 + 当前会话 + 是否正在生成。
@immutable
class ChatState {
  const ChatState({
    required this.sessions,
    required this.currentId,
    required this.streaming,
    this.notice,
  });

  final List<ChatSession> sessions;
  final String currentId;
  final bool streaming;

  /// 「已停止」「连不上服务」这类一次性提示，展示在输入区上方。
  final String? notice;

  ChatSession get current {
    for (final ChatSession session in sessions) {
      if (session.id == currentId) {
        return session;
      }
    }
    return sessions.first;
  }

  ChatState copyWith({
    List<ChatSession>? sessions,
    String? currentId,
    bool? streaming,
    String? notice,
    bool clearNotice = false,
  }) {
    return ChatState(
      sessions: sessions ?? this.sessions,
      currentId: currentId ?? this.currentId,
      streaming: streaming ?? this.streaming,
      notice: clearNotice ? null : (notice ?? this.notice),
    );
  }
}
